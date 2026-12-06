package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.mx.nqboard.factor.service.impl.FactorPhaseFiveIntegrationTest.decimal;
import static org.assertj.core.api.Assertions.assertThat;

class ReplayBookTest {

	private static final String STOCK = "600000.SH";
	private static final LocalDate ENTRY = LocalDate.of(2026, 11, 10);
	private final ObjectMapper mapper = new ObjectMapper();

	@Test
	void creditsDividendsOnPaymentAndOnlySellsDeliveredBonusShares() {
		ReplayBook ledger = book("1100", false);
		List<BacktestFillEntity> rows = new ArrayList<>();
		LocalDate ex = ENTRY.plusDays(1);
		LocalDate paid = ex.plusDays(1);
		ledger.tick(ENTRY, market("10", "1"), selection(ex), empty(), Map.of(), rows);
		assertThat(rows).anyMatch(row -> "BUY".equals(row.getSide()) && row.getQuantity() == 100);

		var raw = mapper.createObjectNode().put("ts_code", STOCK).put("record_date", "20261110")
				.put("ex_date", "20261111").put("pay_date", "20261112").put("div_listdate", "20261112")
				.put("cash_per_share", 1).put("bonus_per_share", decimal("0.10"));
		ledger.tick(ex, market("9", "1.2"), null, empty(), Map.of(STOCK, new FactorDailyDataStore.Row(8L, raw)), rows);
		assertThat(rows).anyMatch(row -> "CASH_OR_BONUS".equals(row.getReason()) && row.getQuantity() == 10);
		assertThat(rows).anyMatch(row -> "SELL_LIMIT_DOWN".equals(row.getReason()) && row.getQuantity() == 0);
		assertThat(rows).noneMatch(row -> "ADJ_FACTOR_FALLBACK".equals(row.getReason()));
		assertThat(ledger.pending()).isTrue();

		ledger.tick(paid, market("10", "1.2"), null, empty(), Map.of(), rows);
		assertThat(rows).anyMatch(row -> "SELL".equals(row.getSide()) && row.getQuantity() == 110 && row.getTradeDate().equals(paid));
		assertThat(ledger.pending()).isFalse();
		assertThat(ledger.trips()).hasSize(1);
		assertThat(ledger.trips().get(0).getPnl()).isEqualByComparingTo("200");
	}

	@Test
	void roundsLotsAndNeverUsesCashNeededForFees() {
		ReplayBook ledger = book("1002", true);
		List<BacktestFillEntity> rows = new ArrayList<>();
		ledger.tick(ENTRY, market("10", "1"), selection(ENTRY.plusDays(1)), empty(), Map.of(), rows);
		assertThat(rows).singleElement().satisfies(row -> {
			assertThat(row.getReason()).isEqualTo("INSUFFICIENT_CASH_OR_LOT");
			assertThat(row.getQuantity()).isZero();
		});
		assertThat(ledger.pending()).isFalse();
	}

	@Test
	void excludesHoldingPeriodsThatCrossASampleBoundary() {
		var split = new PortfolioReplayWorker.SampleSplit(ENTRY, ENTRY.plusDays(3));
		var crossed = new ReplayBook.RoundTrip(ENTRY.minusDays(1), ENTRY, "NORMAL", "801780.SI", 1,
				BigDecimal.ZERO, BigDecimal.TEN);
		var uncrossed = new ReplayBook.RoundTrip(ENTRY, ENTRY.plusDays(1), "NORMAL", "801780.SI", 1,
				BigDecimal.ZERO, BigDecimal.TEN);
		assertThat(split.bucket(crossed)).isEqualTo("CROSSES_BOUNDARY");
		assertThat(split.bucket(uncrossed)).isEqualTo("VALIDATION");
	}

	private ReplayBook book(String cash, boolean costs) {
		var run = new BacktestRunEntity();
		run.setId(1L);
		run.setAttempt(1);
		run.setInitialCash(decimal(cash));
		return new ReplayBook(run, BacktestGroupEnum.CANDIDATE,
				ReplayPolicy.fromRequest(new com.mx.nqboard.factor.api.dto.DailyBacktestDTO()), mapper, costs, true);
	}

	private DailyResearchInputs.TradeDay market(String price, String factor) {
		BigDecimal value = decimal(price);
		var bars = Map.of(STOCK, new FactorDailyDataStore.Bar(11, value, value, value, value, value, decimal("1000000")));
		var limits = Map.of(STOCK, new FactorDailyDataStore.Row(12, mapper.createObjectNode().put("up_limit", 12).put("down_limit", 9)));
		var adjustment = Map.of(STOCK, new FactorDailyDataStore.Row(13, mapper.createObjectNode().put("adj_factor", decimal(factor))));
		return new DailyResearchInputs.TradeDay(true, bars, limits, adjustment, null, null);
	}

	private ReplayBook.Selection selection(LocalDate exit) {
		var rank = new DailySelectionEngine.Rank("STOCK", STOCK, "801780.SI", "SELECTED", 1,
				BigDecimal.ONE, Map.of("averageAmount", decimal("22000000")));
		var result = new DailySelectionEngine.Result(true, "NORMAL", null, 1, List.of(STOCK),
				List.of(), List.of(STOCK), List.of(rank), Map.of());
		return ReplayBook.Selection.of(ENTRY.minusDays(1), exit, 123L, result);
	}

	private static ReplayMarketTape.Frame empty() {
		return new ReplayMarketTape.Frame(Map.of(), Map.of());
	}

}
