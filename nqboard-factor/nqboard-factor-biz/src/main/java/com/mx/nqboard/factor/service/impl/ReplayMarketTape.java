package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.mx.nqboard.factor.api.entity.FactorAgentJobEntity;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.api.entity.ScenarioVersionEntity;
import com.mx.nqboard.factor.mapper.FactorAgentJobMapper;
import com.mx.nqboard.factor.mapper.IntradayMinuteMapper;
import com.mx.nqboard.factor.mapper.RuleSignalMapper;
import com.mx.nqboard.factor.mapper.ScenarioCardMapper;
import com.mx.nqboard.factor.mapper.ScenarioVersionMapper;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.mx.nqboard.factor.service.impl.DailyResearchInputs.positive;

@Repository
@RequiredArgsConstructor
public class ReplayMarketTape {

	private static final String BENCHMARK = "000001.SH";
	private static final Set<String> HISTORICAL = Set.of("stk_mins", "idx_mins");
	private static final Set<String> UNKNOWN = Set.of("WAITING_MINUTE", "STOCK_MINUTE_GAP", "WINDOW_DATA_GAP",
			"PEER_OR_BENCHMARK_GAP");
	private static final LocalTime CLOSE = LocalTime.of(15, 0);

	private final IntradayMinuteMapper minutes;
	private final ScenarioCardMapper cards;
	private final ScenarioVersionMapper versions;
	private final RuleSignalMapper signals;
	private final FactorAgentJobMapper agents;
	private final FactorIntradayStore json;

	public Map<String, NavigableMap<LocalDateTime, Bar>> bars(LocalDate date, Set<String> symbols, LocalDateTime cutoff) {
		Map<String, NavigableMap<LocalDateTime, Bar>> result = new HashMap<>();
		if (symbols.isEmpty() || cutoff.isBefore(date.atTime(IntradayVwapRule.FIRST))) return result;
		minutes.selectList(lambdaQuery(IntradayMinuteEntity.class).in(IntradayMinuteEntity::getStockCode, symbols)
				.between(IntradayMinuteEntity::getMinuteEnd, date.atTime(IntradayVwapRule.FIRST), date.atTime(CLOSE))
				.le(IntradayMinuteEntity::getAvailableAt, cutoff).le(IntradayMinuteEntity::getMinuteEnd, cutoff))
				.stream().filter(row -> continuous(row.getMinuteEnd()) && admissible(row))
				.sorted(Comparator.comparing((IntradayMinuteEntity row) -> HISTORICAL.contains(row.getSource()))
						.thenComparing(IntradayMinuteEntity::getAvailableAt).thenComparing(IntradayMinuteEntity::getId))
				.forEach(row -> result.computeIfAbsent(row.getStockCode(), ignored -> new TreeMap<>())
						.putIfAbsent(row.getMinuteEnd(), new Bar(row.getId(), row.getMinuteEnd(), row.getOpenPrice(),
								row.getHighPrice(), row.getLowPrice(), row.getClosePrice(), row.getVolume(), row.getAmount(),
								HISTORICAL.contains(row.getSource()) ? row.getMinuteEnd() : row.getAvailableAt(), row.getSource())));
		return result;
	}

	private static boolean admissible(IntradayMinuteEntity row) {
		return positive(row.getOpenPrice()) && positive(row.getHighPrice()) && positive(row.getLowPrice())
				&& positive(row.getClosePrice()) && row.getVolume() != null && row.getVolume().signum() >= 0
				&& row.getAmount() != null && row.getAmount().signum() >= 0
				&& (HISTORICAL.contains(row.getSource()) || (!row.getAvailableAt().isBefore(row.getMinuteEnd())
				&& !row.getAvailableAt().isAfter(row.getMinuteEnd().plusSeconds(IntradayVwapRule.GRACE_SECONDS))));
	}

	static boolean continuous(LocalDateTime time) {
		return IntradayVwapRule.closedSessionMinute(time) || time.getSecond() == 0 && time.getNano() == 0
				&& time.toLocalTime().isAfter(IntradayVwapRule.LAST) && !time.toLocalTime().isAfter(CLOSE);
	}

	public Frame frame(LocalDate day, LocalDateTime cutoff, ReplayBook.Selection selection,
			Map<String, FactorDailyDataStore.Bar> baselines, BigDecimal benchmarkClose, Set<String> held) {
		Map<String, ScenarioCardEntity> frozen = cards.selectList(lambdaQuery(ScenarioCardEntity.class)
				.eq(ScenarioCardEntity::getTargetDate, day).eq(ScenarioCardEntity::getSnapshotId, selection.getSnapshotId())
				.orderByDesc(ScenarioCardEntity::getId)).stream()
				.collect(Collectors.toMap(ScenarioCardEntity::getStockCode, Function.identity(), (first, later) -> first));
		Map<Long, List<ScenarioVersionEntity>> history = frozen.isEmpty() ? Map.of()
				: versions.selectList(lambdaQuery(ScenarioVersionEntity.class)
						.in(ScenarioVersionEntity::getCardId, frozen.values().stream().map(ScenarioCardEntity::getId).toList())
						.le(ScenarioVersionEntity::getCutoff, cutoff).orderByAsc(ScenarioVersionEntity::getVersionNo))
						.stream().collect(Collectors.groupingBy(ScenarioVersionEntity::getCardId));
		Map<Long, RuleSignalEntity> archived = frozen.isEmpty() ? Map.of()
				: signals.selectList(lambdaQuery(RuleSignalEntity.class)
						.in(RuleSignalEntity::getCardId, frozen.values().stream().map(ScenarioCardEntity::getId).toList())
						.eq(RuleSignalEntity::getPattern, IntradayVwapRule.PATTERN).le(RuleSignalEntity::getReceivedAt, cutoff))
						.stream().collect(Collectors.toMap(RuleSignalEntity::getCardId, Function.identity()));
		Map<Long, FactorAgentJobEntity> reviews = archived.isEmpty() ? Map.of()
				: agents.selectList(lambdaQuery(FactorAgentJobEntity.class)
						.in(FactorAgentJobEntity::getTargetId, archived.values().stream().map(RuleSignalEntity::getId).toList())
						.eq(FactorAgentJobEntity::getTask, FactorAgentContract.REVIEW)
						.le(FactorAgentJobEntity::getFinishedAt, cutoff).orderByDesc(FactorAgentJobEntity::getId))
						.stream().collect(Collectors.toMap(FactorAgentJobEntity::getTargetId, Function.identity(), (first, later) -> first));
		Map<String, IntradayVwapRule.Plan> plans = new LinkedHashMap<>();
		Set<String> cancelled = new LinkedHashSet<>();
		Set<String> symbols = new LinkedHashSet<>(held);
		for (String code : selection.getRanks().getSelected()) {
			ScenarioCardEntity card = frozen.get(code);
			List<ScenarioVersionEntity> cardVersions = card == null ? List.of() : history.getOrDefault(card.getId(), List.of());
			if (cardVersions.stream().anyMatch(row -> "CANCELLED".equals(row.getStatus()))) {
				cancelled.add(code);
				continue;
			}
			IntradayVwapRule.Plan plan = cardVersions.isEmpty() ? reconstructed(day, code, selection, baselines, benchmarkClose)
					: archivedPlan(day, code, card, cardVersions.get(0));
			plans.put(code, plan);
			symbols.add(code);
			symbols.addAll(plan.getPeers().keySet());
			symbols.add(plan.getBenchmarkCode());
		}
		var all = bars(day, symbols, cutoff);
		Map<LocalDateTime, Map<String, Bar>> byMinute = new TreeMap<>();
		all.forEach((symbol, rows) -> rows.forEach((time, row) ->
				byMinute.computeIfAbsent(time, ignored -> new HashMap<>()).put(symbol, row)));
		Map<String, Decision> decisions = new LinkedHashMap<>();
		for (String code : selection.getRanks().getSelected()) {
			if (cancelled.contains(code)) {
				decisions.put(code, Decision.empty("CARD_CANCELLED", "NOT_REQUIRED"));
				continue;
			}
			ScenarioCardEntity card = frozen.get(code);
			RuleSignalEntity signal = card == null ? null : archived.get(card.getId());
			var review = signal == null ? null : reviews.get(signal.getId());
			decisions.put(code, decide(plans.get(code), cutoff, byMinute, signal, review));
		}
		return new Frame(all, decisions);
	}

	private IntradayVwapRule.Plan archivedPlan(LocalDate date, String code, ScenarioCardEntity card, ScenarioVersionEntity initial) {
		JsonNode plan = json.json(card.getPlan());
		Map<String, BigDecimal> peers = new LinkedHashMap<>();
		plan.path("peers").forEach(peer -> {
			if (peer.path("lastClose").isNumber() && positive(peer.path("lastClose").decimalValue())) {
				peers.put(peer.path("code").asText(), peer.path("lastClose").decimalValue());
			}
		});
		return new IntradayVwapRule.Plan(date, initial.getCutoff(), code, peers, BENCHMARK,
				plan.path("benchmarkClose").isNumber() && positive(plan.path("benchmarkClose").decimalValue())
						? plan.path("benchmarkClose").decimalValue() : null);
	}

	private IntradayVwapRule.Plan reconstructed(LocalDate date, String code, ReplayBook.Selection selection,
			Map<String, FactorDailyDataStore.Bar> prices, BigDecimal benchmarkClose) {
		var own = selection.getByCode().get(code);
		Map<String, BigDecimal> peers = new LinkedHashMap<>();
		if (own != null && own.getSector() != null) {
			selection.getByCode().values().stream().filter(row -> own.getSector().equals(row.getSector()) && !code.equals(row.getCode()))
					.map(DailySelectionEngine.Rank::getCode).filter(prices::containsKey)
					.filter(peer -> positive(prices.get(peer).getClose()) && positive(prices.get(peer).getAmount()))
					.sorted(Comparator.<String, BigDecimal>comparing(peer -> prices.get(peer).getAmount()).reversed()
							.thenComparing(Comparator.naturalOrder())).limit(5)
					.forEach(peer -> peers.put(peer, prices.get(peer).getClose()));
		}
		return new IntradayVwapRule.Plan(date, date.atTime(8, 30), code, peers, BENCHMARK,
				positive(benchmarkClose) ? benchmarkClose : null);
	}

	private Decision decide(IntradayVwapRule.Plan plan, LocalDateTime cutoff, Map<LocalDateTime, Map<String, Bar>> tape,
			RuleSignalEntity signal, FactorAgentJobEntity review) {
		LocalDateTime sessionEnd = plan.getDate().atTime(IntradayVwapRule.LAST);
		LocalDateTime finalEvidence = sessionEnd.plusSeconds(IntradayVwapRule.GRACE_SECONDS);
		if (plan.getPeers().size() < 3 || plan.getBenchmarkClose() == null) {
			return Decision.empty("PEER_OR_BENCHMARK_BASELINE_MISSING", "MINUTE_DATA_MISSING");
		}
		Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> quotes = new TreeMap<>();
		Set<String> codes = new LinkedHashSet<>(plan.getPeers().keySet());
		codes.add(plan.getCode());
		codes.add(plan.getBenchmarkCode());
		boolean strict = signal != null;
		LocalDateTime strictEnd = strict ? signal.getReceivedAt() : cutoff;
		tape.forEach((time, bars) -> {
			Map<String, IntradayVwapRule.Quote> observed = new HashMap<>();
			bars.forEach((code, row) -> {
				if (codes.contains(code) && !row.getVisibleAt().isAfter(strictEnd) && (!strict || !row.historical())) {
					observed.put(code, row.quote());
				}
			});
			quotes.put(time, observed);
		});
		IntradayVwapRule.Result replay = IntradayVwapRule.evaluate(plan, quotes, earlier(strictEnd, finalEvidence));
		boolean archived = strict && "TRIGGERED".equals(replay.getReason()) && Objects.equals(replay.getMinute(), signal.getTriggerMinute());
		if (strict && !archived) {
			tape.forEach((time, bars) -> bars.forEach((code, row) -> {
				if (codes.contains(code)) quotes.get(time).put(code, row.quote());
			}));
			replay = IntradayVwapRule.evaluate(plan, quotes, earlier(cutoff, finalEvidence));
		}
		if (!"TRIGGERED".equals(replay.getReason())) {
			if (cutoff.isBefore(finalEvidence) || UNKNOWN.contains(replay.getReason())) {
				return Decision.empty("MINUTE_DATA_MISSING", "MINUTE_DATA_MISSING");
			}
			return Decision.empty(replay.getReason(), "NOT_REQUIRED");
		}
		LocalDateTime trigger = replay.getMinute();
		if (!archived) {
			LocalDateTime completeAt = trigger;
			for (String code : quotes.get(trigger).keySet()) {
				LocalDateTime visible = tape.get(trigger).get(code).getVisibleAt();
				if (visible.isAfter(completeAt)) completeAt = visible;
			}
			if (!IntradayVwapRule.publishable(trigger, completeAt)) {
				return Decision.empty("MINUTE_DATA_MISSING", "MINUTE_DATA_MISSING");
			}
		}
		LocalDateTime decisionTime = archived ? signal.getReceivedAt() : tape.get(trigger).entrySet().stream()
				.filter(entry -> codes.contains(entry.getKey())).map(entry -> entry.getValue().getVisibleAt())
				.max(Comparator.naturalOrder()).orElse(trigger);
		if (hasOrderWindow(plan.getDate(), decisionTime) && !hasExecutionBar(plan, decisionTime, tape)) {
			return new Decision("EXECUTION_MINUTE_GAP", "MINUTE_DATA_MISSING", null, null, null,
					archived ? signal.getId().toString() : null, null, null, trigger, null);
		}
		Object reference = archived ? signal.getId().toString() : null;
		LocalDateTime invalidAt = invalidation(plan, replay, tape, codes, decisionTime, cutoff);
		if (archived && signal.getInvalidation() != null) {
			String noticed = json.json(signal.getInvalidation()).path("visibleAt").asText("");
			if (!noticed.isBlank()) {
				LocalDateTime seen = LocalDateTime.parse(noticed);
				if (!seen.isAfter(cutoff)) invalidAt = invalidAt == null ? seen : earlier(invalidAt, seen);
			}
		}
		if (!archived || review == null || !Objects.equals(review.getCardVersion(), signal.getCardVersion())) {
			return new Decision("TRIGGERED", "AGENT_NO_ARCHIVE", decisionTime, null, invalidAt,
					Objects.toString(reference, null), null, null, trigger, null);
		}
		LocalDateTime confirmed = review.getFinishedAt();
		boolean accepted = "CONFIRMED".equals(review.getStatus()) && review.getReturnedAt() != null
				&& !review.getReturnedAt().isBefore(decisionTime) && !confirmed.isBefore(review.getReturnedAt())
				&& confirmed.isBefore(review.getDeadline()) && confirmed.isBefore(sessionEnd)
				&& (invalidAt == null || confirmed.isBefore(invalidAt));
		String agentStatus = accepted ? "CONFIRMED" : "CONFIRMED".equals(review.getStatus()) ? "AGENT_EXPIRED"
				: "FAILED".equals(review.getStatus()) || "EXPIRED".equals(review.getStatus())
				? Objects.toString(review.getErrorCode(), "AGENT_" + review.getStatus()) : "AGENT_" + review.getStatus();
		if (accepted && hasOrderWindow(plan.getDate(), confirmed) && !hasExecutionBar(plan, confirmed, tape)) {
			accepted = false;
			agentStatus = "AGENT_EXECUTION_GAP";
		}
		Long latency = review.getReturnedAt() == null ? null : Duration.between(decisionTime, review.getReturnedAt()).toMillis();
		return new Decision("TRIGGERED", agentStatus, decisionTime, accepted ? confirmed : null, invalidAt,
				signal.getId().toString(), review.getId().toString(), review.getWorkflowRunId(), trigger, latency);
	}

	static List<LocalDateTime> entryWindow(LocalDate date, LocalDateTime observed) {
		return IntradayVwapRule.minutes(date, date.atTime(IntradayVwapRule.LAST)).stream()
				.filter(end -> !end.minusMinutes(1).isBefore(observed)).limit(ReplayPolicy.ENTRY_MINUTES).toList();
	}

	private static boolean hasOrderWindow(LocalDate date, LocalDateTime observed) {
		return !observed.isAfter(date.atTime(IntradayVwapRule.LAST).minusMinutes(1));
	}

	private static boolean hasExecutionBar(IntradayVwapRule.Plan plan, LocalDateTime observed,
			Map<LocalDateTime, Map<String, Bar>> tape) {
		return entryWindow(plan.getDate(), observed).stream()
				.anyMatch(end -> tape.getOrDefault(end, Map.of()).containsKey(plan.getCode()));
	}

	private static LocalDateTime invalidation(IntradayVwapRule.Plan plan, IntradayVwapRule.Result replay,
			Map<LocalDateTime, Map<String, Bar>> tape, Set<String> codes, LocalDateTime decisionTime, LocalDateTime cutoff) {
		for (LocalDateTime minute : IntradayVwapRule.minutes(plan.getDate(), cutoff)) {
			if (!minute.isAfter(replay.getMinute())) continue;
			var rows = tape.getOrDefault(minute, Map.of());
			Map<String, IntradayVwapRule.Quote> quotes = new HashMap<>();
			LocalDateTime seen = minute;
			for (String code : codes) {
				Bar row = rows.get(code);
				if (row == null) continue;
				quotes.put(code, row.quote());
				if (row.getVisibleAt().isAfter(seen)) seen = row.getVisibleAt();
			}
			Bar own = rows.get(plan.getCode());
			var strength = IntradayVwapRule.strength(plan, quotes);
			if ((own != null && own.getVolume().signum() > 0 && own.getLow().compareTo(replay.getPullbackLow()) < 0)
					|| (strength.isUsable() && !strength.isStrong())) {
				return seen.isBefore(decisionTime) ? decisionTime : seen;
			}
		}
		return null;
	}

	private static LocalDateTime earlier(LocalDateTime first, LocalDateTime second) {
		return first.isBefore(second) ? first : second;
	}

	@Value
	static class Bar {
		long id;
		LocalDateTime end;
		BigDecimal open;
		BigDecimal high;
		BigDecimal low;
		BigDecimal close;
		BigDecimal volume;
		BigDecimal amount;
		LocalDateTime visibleAt;
		String source;

		boolean historical() {
			return HISTORICAL.contains(source);
		}

		IntradayVwapRule.Quote quote() {
			return new IntradayVwapRule.Quote(Long.toString(id), high, low, close, volume, amount);
		}
	}

	@Value
	static class Frame {
		Map<String, NavigableMap<LocalDateTime, Bar>> bars;
		Map<String, Decision> decisions;
	}

	@Value
	static class Decision {
		String ruleStatus;
		String agentStatus;
		LocalDateTime ruleAt;
		LocalDateTime agentAt;
		LocalDateTime invalidAt;
		String signalId;
		String agentId;
		String workflowRunId;
		LocalDateTime trigger;
		Long latencyMillis;

		static Decision empty(String rule, String agent) {
			return new Decision(rule, agent, null, null, null, null, null, null, null, null);
		}

		boolean common() {
			return !"MINUTE_DATA_MISSING".equals(agentStatus) && !"AGENT_NO_ARCHIVE".equals(agentStatus)
					&& !"AGENT_EXECUTION_GAP".equals(agentStatus);
		}
	}

}
