package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.entity.SelectionTaskEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * @author SpicyRabbitLeg
 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "factor.research.enabled", havingValue = "true")
public class FactorResearchWorker {

	private final FactorResearchStore store;
	private final FactorDailyDataStore snapshots;
	private final DailyResearchInputs inputs;
	private final ObjectMapper mapper;
	private final PortfolioReplayWorker portfolioReplay;

	@Scheduled(fixedDelayString = "${factor.research.selection-poll-millis:5000}", scheduler = "factorResearchScheduler")
	public void select() {
		SelectionTaskEntity task = store.claimSelection();
		if (task == null) {
			return;
		}
		try {
			SnapshotEntity snapshot = snapshots.snapshot(task.getSnapshotId());
			if (snapshot == null) {
				store.finishSelection(task, "FAILED");
				return;
			}
			if (snapshot.getTradeDate().isBefore(DailySelectionEngine.FIRST_SELECTION_DATE)) {
				store.finishSelection(task, "SKIPPED");
				return;
			}
			DailyResearchInputs.Session session = inputs.open(snapshot.getTradeDate(), snapshot.getTargetDate(), store.now());
			DailySelectionEngine.Result result = session.select(snapshot);
			store.publish(task, snapshot, result, session.manifest());
			log.info("因子选股任务 {}，快照 {}，状态 {}，候选 {} 只", task.getId(), snapshot.getId(),
					result.isReady() ? "READY" : "WAITING_DATA", result.getSelected().size());
		}
		catch (RuntimeException ex) {
			log.error("因子选股任务 {} 执行失败", task.getId(), ex);
			store.finishSelection(task, "FAILED");
		}
	}

	@Scheduled(fixedDelayString = "${factor.research.backtest-poll-millis:5000}", scheduler = "factorResearchScheduler")
	public void backtest() {
		BacktestRunEntity run = store.claimBacktest();
		if (run == null) {
			return;
		}
		try {
			runBacktest(run);
		}
		catch (FactorResearchStore.LeaseLostException ex) {
			log.info("回测任务 {} 已被其他工作线程接管", run.getId());
		}
		catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException ex) {
			log.error("回测任务 {} 执行失败", run.getId(), ex);
			store.finishBacktest(run, "FAILED", null, "BACKTEST_EXECUTION_FAILED");
		}
	}

	void runBacktest(BacktestRunEntity run) throws com.fasterxml.jackson.core.JsonProcessingException {
		var groups = mapper.readValue(run.getExperimentGroups(), BacktestGroupEnum[].class);
		if (ReplayPolicy.COST_MODEL.equals(run.getCostModel())) {
			portfolioReplay.run(run, groups);
			return;
		}
		DailyResearchInputs.Session session = inputs.open(run.getStartDate(), run.getEndDate(), run.getCutoffAt());
		Map<BacktestGroupEnum, DailyPortfolioBook> net = new EnumMap<>(BacktestGroupEnum.class);
		Map<BacktestGroupEnum, DailyPortfolioBook> gross = new EnumMap<>(BacktestGroupEnum.class);
		for (BacktestGroupEnum group : groups) {
			net.put(group, new DailyPortfolioBook(run, group, true));
			gross.put(group, new DailyPortfolioBook(run, group, false));
		}

		List<Map<String, Object>> invalid = new ArrayList<>();
		Map<LocalDate, DailyPortfolioBook.Signal> orders = new LinkedHashMap<>();
		Map<String, Integer> exclusions = new LinkedHashMap<>();
		List<Map<String, Object>> decisions = new ArrayList<>();
		int valid = 0;
		int selected = 0;
		int paired = 0;
		int cashDays = 0;
		LocalDate lastExit = run.getEndDate();
		LocalDate lateLimit = run.getEndDate().plusDays(40).isBefore(run.getCutoffAt().toLocalDate())
				? run.getEndDate().plusDays(40) : run.getCutoffAt().toLocalDate();
		long daysToRun = Math.max(1, ChronoUnit.DAYS.between(run.getStartDate(), run.getEndDate()) + 1);
		BigDecimal firstBenchmark = null;
		BigDecimal latestBenchmark = null;

		for (LocalDate day = run.getStartDate(); !day.isAfter(lateLimit); day = day.plusDays(1)) {
			boolean isSignalDate = !day.isAfter(run.getEndDate());
			if (!isSignalDate && day.isAfter(lastExit)
					&& net.values().stream().noneMatch(DailyPortfolioBook::hasOpenPositions)
					&& gross.values().stream().noneMatch(DailyPortfolioBook::hasOpenPositions)) {
				break;
			}
			Boolean open = session.calendar().getDays().get(day);
			if (!Boolean.TRUE.equals(open)) {
				if (open == null && isSignalDate) {
					exclude(invalid, exclusions, day, "CALENDAR_MISSING");
				}
				continue;
			}
			DailyResearchInputs.TradeDay market = session.trade(day);
			DailyPortfolioBook.Signal ordersToday = orders.remove(day);
			List<BacktestFillEntity> events = new ArrayList<>();
			for (DailyPortfolioBook ledger : net.values()) ledger.tick(day, market, ordersToday, events);
			for (DailyPortfolioBook ledger : gross.values()) ledger.tick(day, market, ordersToday, List.of());
			if (firstBenchmark == null && DailyResearchInputs.positive(market.getBenchmarkOpen())) {
				firstBenchmark = market.getBenchmarkOpen();
			}
			if (DailyResearchInputs.positive(market.getBenchmarkClose())) {
				latestBenchmark = market.getBenchmarkClose();
			}

			if (isSignalDate) {
				LocalDate entry = session.calendar().next(day);
				LocalDate exit = entry == null ? null : session.calendar().next(entry);
				SnapshotEntity frozen = snapshots.snapshot(day, run.getCutoffAt());
				String reason = frozen == null ? "SNAPSHOT_MISSING"
						: exit == null || exit.isAfter(lateLimit) || !session.trade(entry).isComplete()
								|| !session.trade(exit).isComplete() ? "ENTRY_OR_EXIT_DATA_MISSING" : null;
				DailySelectionEngine.Result result = reason == null ? session.select(frozen) : null;
				if (result != null && !result.isReady()) {
					reason = result.getReason();
				}
				if (reason != null) {
					exclude(invalid, exclusions, day, reason);
				}
				else {
					valid++;
					selected += result.getSelected().size();
					paired += result.getNearMiss().size();
					decisions.add(Map.of("date", day.toString(), "snapshotId", frozen.getId().toString(),
							"gateStatus", result.getGate(), "selected", result.getSelected().size(),
							"paired", result.getNearMiss().size(), "universe", result.getUniverse().size()));
					if (result.getSelected().isEmpty()) {
						cashDays++;
					}
					else {
						orders.put(entry, new DailyPortfolioBook.Signal(day, exit, frozen.getId(), result));
						if (exit.isAfter(lastExit)) lastExit = exit;
					}
				}
			}
			int progress = (int) Math.min(99, (ChronoUnit.DAYS.between(run.getStartDate(), day) + 1) * 100 / daysToRun);
			store.progress(run, events, progress);
		}

		Map<String, Object> report = new LinkedHashMap<>();
		report.put("historyMode", "HISTORICAL_RECONSTRUCTION");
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
		report.put("costAssumptions", Map.of("commissionRate", "0.00025", "minimumCommission", "5",
				"slippageRate", "0.0005", "lot", 100, "feesByTradeDate", true, "adjustment", "ADJ_FACTOR_EQUIVALENT",
				"maxUnwindCalendarDays", 40, "maxFractionOfPriorAverageAmount", "0.01"));
		report.put("benchmarkCode", "000001.SH");
		report.put("benchmarkReturn", firstBenchmark == null || latestBenchmark == null ? null
				: latestBenchmark.divide(firstBenchmark, MathContext.DECIMAL64).subtract(BigDecimal.ONE));
		Map<String, Object> summary = new LinkedHashMap<>();
		if (valid > 0) {
			net.forEach((group, ledger) -> summary.put(group.name(), Map.of("net", ledger.report(), "gross", gross.get(group).report())));
		}
		report.put("results", summary);
		if (valid > 0 && gross.containsKey(BacktestGroupEnum.CANDIDATE)) {
			BigDecimal candidate = gross.get(BacktestGroupEnum.CANDIDATE).returnRate();
			if (gross.containsKey(BacktestGroupEnum.NEAR_MISS)) {
				report.put("candidateMinusNearMissGross", candidate.subtract(gross.get(BacktestGroupEnum.NEAR_MISS).returnRate()));
			}
			if (gross.containsKey(BacktestGroupEnum.UNIVERSE_EQUAL)) {
				report.put("candidateMinusUniverseGross", candidate.subtract(gross.get(BacktestGroupEnum.UNIVERSE_EQUAL).returnRate()));
			}
		}
		if (!store.finishBacktest(run, "READY", mapper.valueToTree(report).toString(),
				valid == 0 ? "NO_COMPARABLE_TRADING_DAYS" : null)) {
			throw new FactorResearchStore.LeaseLostException();
		}
		log.info("日频回测 {} 完成，有效决策 {} 天，剔除 {} 天，配对 {}/{}",
				run.getId(), valid, invalid.size(), paired, selected);
	}

	private static void exclude(List<Map<String, Object>> invalid, Map<String, Integer> reasons,
								LocalDate date, String reason) {
		invalid.add(Map.of("date", date.toString(), "reason", reason));
		reasons.merge(reason, 1, Integer::sum);
	}

}
