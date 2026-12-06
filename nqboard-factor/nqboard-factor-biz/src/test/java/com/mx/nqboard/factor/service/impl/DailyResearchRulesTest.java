package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author SpicyRabbitLeg
 */
class DailyResearchRulesTest {

	private final DailySelectionEngine engine = new DailySelectionEngine();

	@Test
	void ranksDeterministicallyAndPairsControlsInsideTheSameIndustry() {
		DailySelectionEngine.Result first = selection(false);
		DailySelectionEngine.Result second = selection(false);
		assertThat(first.isReady()).isTrue();
		assertThat(first.getGate()).isEqualTo("NORMAL");
		assertThat(first.getSelected()).containsExactly("S05", "S15", "S04", "S14");
		assertThat(first.getNearMiss()).containsExactly("S03", "S13", "S02", "S12");
		assertThat(first.getUniverse()).hasSize(10);
		assertThat(first).isEqualTo(second);
	}

	@Test
	void usesAveragePercentileForTiesAndMiddleForSingleton() {
		Map<BigDecimal, BigDecimal> p = DailySelectionEngine.percentiles(
				List.of(new BigDecimal("1.0"), new BigDecimal("1.00"), new BigDecimal("3")), n -> n);
		assertThat(p.get(new BigDecimal("1.0"))).isEqualByComparingTo("0.25");
		assertThat(p.get(new BigDecimal("1.00"))).isEqualByComparingTo("0.25");
		assertThat(p.get(new BigDecimal("3"))).isEqualByComparingTo("1");
		assertThat(DailySelectionEngine.percentiles(List.of("one"), n -> BigDecimal.ONE).get("one"))
				.isEqualByComparingTo("0.5");
	}

	@Test
	void distinguishesAnInvalidSnapshotFromAValidCashDay() {
		DailySelectionEngine.Result thin = engine.evaluate(List.of(), Map.of(), Map.of());
		assertThat(thin.isReady()).isFalse();
		assertThat(thin.getReason()).isEqualTo("INDUSTRY_COVERAGE_BELOW_98_PERCENT");
		DailySelectionEngine.Result closed = selection(true);
		assertThat(closed.isReady()).isTrue();
		assertThat(closed.getGate()).isEqualTo("CLOSED");
		assertThat(closed.getSelected()).isEmpty();
		assertThat(closed.getUniverse()).hasSize(10);
	}

	@Test
	void buysOnlyAtEntryAndRetriesAnExitBlockedAtTheOpen() {
		DailySelectionEngine.Result result = selection(false);
		String code = result.getSelected().get(0);
		BacktestRunEntity run = new BacktestRunEntity();
		run.setId(47L);
		run.setAttempt(1);
		run.setInitialCash(new BigDecimal("100000"));
		DailyPortfolioBook book = new DailyPortfolioBook(run, BacktestGroupEnum.CANDIDATE, true);
		LocalDate entry = LocalDate.of(2026, 11, 24);
		LocalDate exit = entry.plusDays(1);
		List<BacktestFillEntity> events = new ArrayList<>();
		DailyPortfolioBook.Signal signal = new DailyPortfolioBook.Signal(entry.minusDays(1), exit, 19L, result);
		book.tick(entry, market(code, "10", "1"), signal, events);
		assertThat(events).filteredOn(row -> row.getReason() == null).singleElement().satisfies(row -> {
			assertThat(row.getTradeDate()).isEqualTo(entry);
			assertThat(row.getSide()).isEqualTo("BUY");
			assertThat(row.getQuantity()).isEqualTo(1200L);
			assertThat(row.getBarRecordId()).isEqualTo(23L);
		});

		events.clear();
		book.tick(exit, market(code, "9", "1"), null, events);
		assertThat(book.hasOpenPositions()).isTrue();
		assertThat(events).singleElement().extracting(BacktestFillEntity::getReason).isEqualTo("SELL_LIMIT_DOWN");

		events.clear();
		book.tick(exit.plusDays(1), market(code, "10.5", "1.01"), null, events);
		assertThat(book.hasOpenPositions()).isFalse();
		assertThat(events).singleElement().satisfies(row -> {
			assertThat(row.getSide()).isEqualTo("SELL");
			assertThat(row.getReason()).isNull();
			assertThat(row.getFee()).isPositive();
			assertThat(row.getAdjustment()).isPositive();
		});
	}

	private DailySelectionEngine.Result selection(boolean closed) {
		List<DailySelectionEngine.Stock> stocks = new ArrayList<>();
		Map<String, BigDecimal> previous = new LinkedHashMap<>();
		for (int sector = 0; sector < 2; sector++) {
			for (int rank = 1; rank <= 5; rank++) {
				String code = "S" + sector + rank;
				BigDecimal returnRate = new BigDecimal((closed ? "-" : "") + "0.0" + (rank + sector));
				stocks.add(new DailySelectionEngine.Stock(code, code, List.of("I" + sector), null, true, true, false, false,
						returnRate, BigDecimal.valueOf(rank), new BigDecimal("100000000"),
						new BigDecimal("0." + rank)));
				previous.put(code, returnRate);
			}
		}
		return engine.evaluate(stocks, previous, Map.of("I0", "行业一", "I1", "行业二"));
	}

	private DailyResearchInputs.TradeDay market(String code, String open, String factor) {
		ObjectMapper mapper = new ObjectMapper();
		BigDecimal reference = new BigDecimal(open);
		var row = new FactorDailyDataStore.Bar(23, reference, reference, reference, reference, BigDecimal.TEN, BigDecimal.TEN);
		var bounds = new FactorDailyDataStore.Row(22, mapper.createObjectNode()
				.put("up_limit", new BigDecimal("11")).put("down_limit", new BigDecimal("9")));
		var adjusted = new FactorDailyDataStore.Row(24, mapper.createObjectNode().put("adj_factor", new BigDecimal(factor)));
		return new DailyResearchInputs.TradeDay(true, Map.of(code, row), Map.of(code, bounds), Map.of(code, adjusted),
				BigDecimal.TEN, BigDecimal.TEN);
	}

}
