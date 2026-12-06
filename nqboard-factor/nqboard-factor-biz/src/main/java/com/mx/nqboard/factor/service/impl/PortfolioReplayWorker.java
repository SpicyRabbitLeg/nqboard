package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import com.mx.nqboard.factor.utils.FactorHash;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.mx.nqboard.factor.api.enums.BacktestGroupEnum.AGENT_REVIEW;
import static com.mx.nqboard.factor.api.enums.BacktestGroupEnum.MINUTE_RULE;
import static com.mx.nqboard.factor.service.impl.DailyResearchInputs.positive;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;

@Component
@RequiredArgsConstructor
@Slf4j
class PortfolioReplayWorker {

	private final FactorResearchStore store;
	private final FactorDailyDataStore snapshots;
	private final DailyResearchInputs inputs;
	private final ReplayMarketTape marketTape;
	private final ObjectMapper mapper;

	void run(BacktestRunEntity run, BacktestGroupEnum[] groups) {
		var session = inputs.open(run.getStartDate(), run.getEndDate(), run.getCutoffAt());
		var policy = store.replayPolicy(run.getId());
		Map<BacktestGroupEnum, ReplayBook> net = books(run, groups, policy, true);
		Map<BacktestGroupEnum, ReplayBook> gross = books(run, groups, policy, false);
		boolean includesMinutes = net.keySet().stream().anyMatch(BacktestGroupEnum::usesMinutes);
		boolean comparison = net.containsKey(MINUTE_RULE) && net.containsKey(AGENT_REVIEW);
		ReplayBook pairedMinute = comparison ? new ReplayBook(run, MINUTE_RULE, policy, mapper, true, false) : null;
		ReplayBook pairedAgent = comparison ? new ReplayBook(run, AGENT_REVIEW, policy, mapper, true, false) : null;

		Map<LocalDate, ReplayBook.Selection> pending = new LinkedHashMap<>();
		List<Map<String, Object>> invalid = new ArrayList<>();
		List<Map<String, Object>> decisions = new ArrayList<>();
		List<LocalDate> includedDates = new ArrayList<>();
		List<Map<String, Object>> coverage = new ArrayList<>();
		Map<String, Integer> exclusions = new LinkedHashMap<>();
		Map<String, Integer> ruleStatuses = new LinkedHashMap<>();
		Map<String, Integer> agentStatuses = new LinkedHashMap<>();
		List<Long> latencies = new ArrayList<>();
		Map<String, Integer> byWeek = new LinkedHashMap<>();
		int valid = 0;
		int selected = 0;
		int paired = 0;
		int cashDays = 0;
		int ruleCovered = 0;
		int commonCovered = 0;
		int commonTriggered = 0;
		BigDecimal firstBenchmark = null;
		BigDecimal lastBenchmark = null;
		List<Map<String, Object>> benchmarkCurve = new ArrayList<>();
		long dayCount = ChronoUnit.DAYS.between(run.getStartDate(), run.getEndDate()) + 1;
		LocalDate lastDate = run.getEndDate().plusDays(ReplayPolicy.UNWIND_DAYS);
		if (lastDate.isAfter(run.getCutoffAt().toLocalDate())) lastDate = run.getCutoffAt().toLocalDate();
		for (LocalDate day = run.getStartDate(); !day.isAfter(lastDate); day = day.plusDays(1)) {
			boolean decisionDate = !day.isAfter(run.getEndDate());
			if (!decisionDate && pending.isEmpty() && net.values().stream().noneMatch(ReplayBook::pending)
					&& gross.values().stream().noneMatch(ReplayBook::pending)
					&& (!comparison || !pairedMinute.pending() && !pairedAgent.pending())) break;
			Boolean open = session.calendar().getDays().get(day);
			if (!Boolean.TRUE.equals(open)) {
				if (open == null && decisionDate) exclude(invalid, exclusions, day, "CALENDAR_MISSING");
				continue;
			}

			ReplayBook.Selection selection = pending.remove(day);
			DailyResearchInputs.TradeDay current = session.trade(day);
			Set<String> held = new LinkedHashSet<>();
			if (includesMinutes) {
				net.forEach((group, book) -> { if (group.usesMinutes()) held.addAll(book.symbols()); });
				gross.forEach((group, book) -> { if (group.usesMinutes()) held.addAll(book.symbols()); });
				if (comparison) {
					held.addAll(pairedMinute.symbols());
					held.addAll(pairedAgent.symbols());
				}
			}
			ReplayMarketTape.Frame frame;
			if (includesMinutes && selection != null) {
				var base = session.trade(selection.getDate());
				frame = marketTape.frame(day, run.getCutoffAt(), selection, base.getBars(), base.getBenchmarkClose(), held);
				for (var entry : frame.getDecisions().entrySet()) {
					var result = entry.getValue();
					ruleStatuses.merge(result.getRuleStatus(), 1, Integer::sum);
					agentStatuses.merge(result.getAgentStatus(), 1, Integer::sum);
					if (!"MINUTE_DATA_MISSING".equals(result.getAgentStatus())) ++ruleCovered;
					if (result.common()) {
						++commonCovered;
						if (result.getRuleAt() != null) ++commonTriggered;
					}
					if (result.getLatencyMillis() != null && result.getLatencyMillis() >= 0) latencies.add(result.getLatencyMillis());
					if (result.getAgentAt() != null) byWeek.merge(week(day), 1, Integer::sum);
					Map<String, Object> row = new LinkedHashMap<>();
					row.put("date", day.toString());
					row.put("symbol", entry.getKey());
					row.put("snapshotId", Long.toString(selection.getSnapshotId()));
					row.put("ruleStatus", result.getRuleStatus());
					row.put("agentStatus", result.getAgentStatus());
					row.put("common", result.common());
					row.put("ruleSignalId", result.getSignalId());
					row.put("agentJobId", result.getAgentId());
					row.put("minuteEvidence", result.getRuleAt() == null ? null
							: result.getSignalId() == null ? "RECONSTRUCTED" : "ARCHIVED");
					row.put("trigger", Objects.toString(result.getTrigger(), null));
					row.put("agentLatencyMillis", result.getLatencyMillis());
					coverage.add(row);
				}
			}
			else {
				frame = new ReplayMarketTape.Frame(includesMinutes && !held.isEmpty()
						? marketTape.bars(day, held, run.getCutoffAt()) : Map.of(), Map.of());
			}
			if (!frame.getBars().isEmpty()) {
				String fingerprint = frame.getBars().keySet().stream().sorted().flatMap(code -> frame.getBars().get(code)
						.values().stream().map(row -> code + ":" + row.getId())).collect(Collectors.joining("|"));
				session.manifest().put(day + ":MINUTE_BAR_SHA256", FactorHash.sha256(fingerprint));
			}
			boolean hasPositions = net.values().stream().anyMatch(ReplayBook::pending)
					|| gross.values().stream().anyMatch(ReplayBook::pending)
					|| comparison && (pairedMinute.pending() || pairedAgent.pending());
			var actions = hasPositions ? session.actions(day) : Map.<String, FactorDailyDataStore.Row>of();
			List<BacktestFillEntity> events = new ArrayList<>();
			for (ReplayBook book : net.values()) book.tick(day, current, selection, frame, actions, events);
			for (ReplayBook book : gross.values()) book.tick(day, current, selection, frame, actions, List.of());
			if (comparison) {
				var eligible = frame.getDecisions().entrySet().stream().filter(row -> row.getValue().common())
						.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
				var common = new ReplayMarketTape.Frame(frame.getBars(), eligible);
				pairedMinute.tick(day, current, selection, common, actions, List.of());
				pairedAgent.tick(day, current, selection, common, actions, List.of());
			}
			if (firstBenchmark == null && positive(current.getBenchmarkOpen())) firstBenchmark = current.getBenchmarkOpen();
			if (positive(current.getBenchmarkClose())) {
				lastBenchmark = current.getBenchmarkClose();
				if (firstBenchmark != null) benchmarkCurve.add(Map.of("date", day.toString(),
						"netValue", lastBenchmark.divide(firstBenchmark, MathContext.DECIMAL64)));
			}

			if (decisionDate) {
				LocalDate target = session.calendar().next(day);
				LocalDate exit = target == null ? null : session.calendar().next(target);
				SnapshotEntity snapshot = snapshots.snapshot(day, run.getCutoffAt());
				String reason = snapshot == null ? "SNAPSHOT_MISSING" : target == null || exit == null || target.isAfter(lastDate)
						|| !session.trade(target).isComplete() ? "ENTRY_OR_EXIT_DATA_MISSING" : null;
				DailySelectionEngine.Result rank = reason == null ? session.select(snapshot) : null;
				if (rank != null && !rank.isReady()) reason = rank.getReason();
				if (reason != null) exclude(invalid, exclusions, day, reason);
				else {
					valid++;
					includedDates.add(day);
					selected += rank.getSelected().size();
					paired += rank.getNearMiss().size();
					decisions.add(Map.of("date", day.toString(), "snapshotId", snapshot.getId().toString(),
							"gateStatus", rank.getGate(), "selected", rank.getSelected().size(), "paired", rank.getNearMiss().size(),
							"universe", rank.getUniverse().size(), "entryDate", target.toString(), "plannedExit", exit.toString()));
					if (rank.getSelected().isEmpty()) cashDays++;
					else pending.put(target, ReplayBook.Selection.of(day, exit, snapshot.getId(), rank));
				}
			}
			int progress = (int) Math.min(99, (ChronoUnit.DAYS.between(run.getStartDate(), day) + 1) * 100 / dayCount);
			store.progress(run, events, progress);
		}

		BigDecimal benchmark = firstBenchmark == null || lastBenchmark == null ? null
				: lastBenchmark.divide(firstBenchmark, MathContext.DECIMAL64).subtract(ONE);
		Map<String, Object> report = new LinkedHashMap<>();
		report.put("historyMode", "PORTFOLIO_REPLAY_V2");
		report.put("stockPool", DailySelectionEngine.POOL);
		report.put("validDecisionDays", valid);
		report.put("unavailableDecisionDays", invalid.size());
		report.put("cashDecisionDays", cashDays);
		report.put("candidateCount", selected);
		report.put("pairedCount", paired);
		report.put("pairRate", selected == 0 ? null : DailySelectionEngine.divide(BigDecimal.valueOf(paired), selected));
		report.put("unavailable", invalid);
		report.put("unavailableByReason", exclusions);
		report.put("decisions", decisions);
		report.put("inputs", session.manifest());
		report.put("costAssumptions", policy.assumptions());
		report.put("frozenPolicy", policy);
		report.put("benchmarkCode", "000001.SH");
		report.put("benchmarkReturn", benchmark);
		report.put("benchmarkCurve", benchmarkCurve);
		report.put("minuteCoverage", Map.of("items", coverage, "selected", selected, "ruleCovered", ruleCovered,
				"commonCovered", commonCovered, "commonTriggered", commonTriggered, "ruleStatuses", ruleStatuses,
				"agentStatuses", agentStatuses, "alertsByWeek", byWeek, "latency", distribution(latencies)));
		if (comparison && commonTriggered > 0) {
			var minuteResult = pairedMinute.report();
			var agentResult = pairedAgent.report();
			report.put("commonComparison", Map.of("minute", minuteResult, "agent", agentResult,
					"agentMinusMinute", ((BigDecimal) agentResult.get("returnRate")).subtract((BigDecimal) minuteResult.get("returnRate"))));
		}
		Map<String, Object> summary = new LinkedHashMap<>();
		Map<String, Object> breakdowns = new LinkedHashMap<>();
		SampleSplit split = SampleSplit.of(policy, includedDates);
		report.put("sampleSplit", split.description());
		if (valid > 0) {
			for (var group : net.keySet()) {
				ReplayBook ledger = net.get(group);
				boolean testable = group == MINUTE_RULE ? ruleCovered > 0
						: group != AGENT_REVIEW || commonTriggered > 0;
				var netResult = ledger.report();
				var grossResult = gross.get(group).report();
				if (testable && benchmark != null) netResult.put("benchmarkExcess", ((BigDecimal) netResult.get("returnRate")).subtract(benchmark));
				summary.put(group.name(), Map.of("net", netResult, "gross", grossResult,
						"available", testable));
				if (testable) breakdowns.put(group.name(), breakdown(ledger.trips(), split));
			}
			difference(report, "candidateMinusNearMissGross", gross, BacktestGroupEnum.NEAR_MISS);
			difference(report, "candidateMinusUniverseGross", gross, BacktestGroupEnum.UNIVERSE_EQUAL);
		}
		report.put("results", summary);
		report.put("breakdowns", breakdowns);
		if (!store.finishBacktest(run, "READY", mapper.valueToTree(report).toString(),
				valid == 0 ? "NO_COMPARABLE_TRADING_DAYS" : null)) throw new FactorResearchStore.LeaseLostException();
		log.info("组合回放 {}，决策日 {}，分钟覆盖 {}，共同触发 {}", run.getId(), valid, ruleCovered, commonTriggered);
	}

	private Map<BacktestGroupEnum, ReplayBook> books(BacktestRunEntity run, BacktestGroupEnum[] groups,
			ReplayPolicy policy, boolean net) {
		Map<BacktestGroupEnum, ReplayBook> books = new EnumMap<>(BacktestGroupEnum.class);
		for (var group : groups) books.put(group, new ReplayBook(run, group, policy, mapper, net, net));
		return books;
	}

	private static void exclude(List<Map<String, Object>> invalid, Map<String, Integer> reasons, LocalDate date, String reason) {
		invalid.add(Map.of("date", date.toString(), "reason", reason));
		reasons.merge(reason, 1, Integer::sum);
	}

	private static void difference(Map<String, Object> report, String label, Map<BacktestGroupEnum, ReplayBook> gross,
			BacktestGroupEnum baseline) {
		if (!gross.containsKey(BacktestGroupEnum.CANDIDATE) || !gross.containsKey(baseline)) return;
		BigDecimal candidateReturn = (BigDecimal) gross.get(BacktestGroupEnum.CANDIDATE).report().get("returnRate");
		report.put(label, candidateReturn.subtract((BigDecimal) gross.get(baseline).report().get("returnRate")));
	}

	private static Map<String, Object> breakdown(List<ReplayBook.RoundTrip> trips, SampleSplit split) {
		return Map.of("bySector", aggregate(trips, row -> Objects.toString(row.getSector(), "UNKNOWN")),
				"byGate", aggregate(trips, ReplayBook.RoundTrip::getGate),
				"byQuarter", aggregate(trips, row -> row.getDecisionDate().getYear() + "Q" + ((row.getDecisionDate().getMonthValue() - 1) / 3 + 1)),
				"byRank", aggregate(trips, row -> Objects.toString(row.getRank(), "UNKNOWN")),
				"bySample", aggregate(trips, split::bucket));
	}

	private static Map<String, Object> aggregate(List<ReplayBook.RoundTrip> trips, Function<ReplayBook.RoundTrip, String> key) {
		Map<String, Object> result = new LinkedHashMap<>();
		trips.stream().collect(Collectors.groupingBy(key, LinkedHashMap::new, Collectors.toList())).forEach((bucket, items) -> {
			BigDecimal pnl = items.stream().map(ReplayBook.RoundTrip::getPnl).reduce(ZERO, BigDecimal::add);
			BigDecimal invested = items.stream().map(ReplayBook.RoundTrip::getCost).reduce(ZERO, BigDecimal::add);
			result.put(bucket, Map.of("closed", items.size(), "pnl", pnl, "capitalWeightedReturn",
					positive(invested) ? pnl.divide(invested, MathContext.DECIMAL64) : ZERO));
		});
		return result;
	}

	private static Map<String, Object> distribution(List<Long> times) {
		var sorted = times.stream().sorted().toList();
		return sorted.isEmpty() ? Map.of("count", 0) : Map.of("count", sorted.size(), "p50Millis",
				sorted.get((sorted.size() - 1) / 2), "p95Millis", sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1),
				"maxMillis", sorted.get(sorted.size() - 1));
	}

	private static String week(LocalDate day) {
		var iso = java.time.temporal.WeekFields.ISO;
		return day.get(iso.weekBasedYear()) + "-W" + day.get(iso.weekOfWeekBasedYear());
	}

	@lombok.Value
	static class SampleSplit {
		LocalDate validation;
		LocalDate sample;

		static SampleSplit of(ReplayPolicy policy, List<LocalDate> dates) {
			if (policy.getValidationStartDate() != null) {
				return new SampleSplit(LocalDate.parse(policy.getValidationStartDate()), LocalDate.parse(policy.getOutOfSampleStartDate()));
			}
			int size = dates.size();
			if (size < 3) return new SampleSplit(null, null);
			int mid = Math.max(1, Math.min(size - 2, size * 3 / 5));
			int late = Math.max(mid + 1, Math.min(size - 1, size * 4 / 5));
			return new SampleSplit(dates.get(mid), dates.get(late));
		}

		String bucket(ReplayBook.RoundTrip trip) {
			if (validation == null) return "INSUFFICIENT_DATES";
			if (trip.getDecisionDate().isBefore(validation)) {
				return trip.getExitDate().isBefore(validation) ? "DEVELOPMENT" : "CROSSES_BOUNDARY";
			}
			if (trip.getDecisionDate().isBefore(sample)) {
				return trip.getExitDate().isBefore(sample) ? "VALIDATION" : "CROSSES_BOUNDARY";
			}
			return "OUT_OF_SAMPLE";
		}

		Map<String, String> description() {
			return validation == null ? Map.of("status", "INSUFFICIENT_DATES")
					: Map.of("validationStartDate", validation.toString(), "outOfSampleStartDate", sample.toString(),
							"crossBoundary", "EXCLUDED_FROM_SAMPLE_COMPARISON");
		}
	}

}
