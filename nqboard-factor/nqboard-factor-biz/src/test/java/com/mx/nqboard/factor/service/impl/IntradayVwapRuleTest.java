package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static com.mx.nqboard.factor.service.impl.IntradayVwapRule.evaluate;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRule.minutes;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author SpicyRabbitLeg
 */
class IntradayVwapRuleTest {

	static final LocalDate DATE = LocalDate.of(2026, 12, 7);
	static final String STOCK = "600000.SH";
	static final String INDEX = TushareIntradaySource.BENCHMARK;
	static final Map<String, BigDecimal> PEERS = Map.of(
			"600001.SH", decimal("10"), "600002.SH", decimal("10"), "600003.SH", decimal("10"),
			"600004.SH", decimal("10"), "600005.SH", decimal("10"));

	@Test
	void replaysFirstPullbackWithExactPeerCoverageAndStableSnapshot() {
		LocalDateTime cutoff = DATE.atTime(9, 46, 18);
		var rows = fixture(cutoff);
		rows.get(DATE.atTime(9, 45)).remove("600005.SH");
		rows.get(DATE.atTime(9, 46)).remove("600005.SH");
		var first = evaluate(plan(), rows, cutoff);
		assertThat(first.getReason()).isEqualTo("TRIGGERED");
		assertThat(first.getPrice()).isEqualByComparingTo("10.12");
		assertThat(first.getStrength().getValid()).isEqualTo(4);
		assertThat(first.getPoints()).hasSize(16);
		var shuffled = new java.util.TreeMap<LocalDateTime, Map<String, IntradayVwapRule.Quote>>(java.util.Comparator.reverseOrder());
		shuffled.putAll(rows);
		assertThat(evaluate(plan(), shuffled, cutoff)).isEqualTo(first);
	}

	@Test
	void lowerLowInvalidatesBeforeBreakoutAndInsufficientPeersWaitThenMarkGap() {
		LocalDateTime trigger = DATE.atTime(9, 46);
		var rows = fixture(trigger);
		rows.get(trigger).put(STOCK, quote(STOCK, "10.15", "9.90", "10.12", "1000"));
		assertThat(evaluate(plan(), rows, trigger.plusSeconds(4)).getReason()).isEqualTo("PULLBACK_INVALIDATED");

		rows.get(trigger).remove("600004.SH");
		rows.get(trigger).remove("600005.SH");
		assertThat(evaluate(plan(), rows, trigger.plusSeconds(20)).getReason()).isEqualTo("WAITING_MINUTE");
		assertThat(evaluate(plan(), rows, trigger.plusSeconds(45)).getReason()).isEqualTo("WINDOW_DATA_GAP");
	}

	@Test
	void lunchKeepsCumulativeVwapAndCutoffExcludesAuctionAndClose() {
		LocalDateTime cutoff = DATE.atTime(14, 59);
		var rows = fixture(cutoff);
		minutes(DATE, cutoff).forEach(minute -> rows.get(minute).put(STOCK, minute.toLocalTime().getHour() < 12
				? quote(STOCK, "10.4", "10", "10.4", "1000")
				: quote(STOCK, "11", "10", "11", "1100")));
		var result = evaluate(plan(), rows, cutoff);
		assertThat(result.getReason()).isEqualTo("SESSION_ENDED");
		assertThat(result.getPoints()).hasSize(237);
		assertThat(result.getPoints().get(119).getMinute()).isEqualTo(DATE.atTime(11, 30));
		assertThat(result.getPoints().get(120).getMinute()).isEqualTo(DATE.atTime(13, 1));
		assertThat(result.getPoints().get(120).getVwap()).isGreaterThan(decimal("10")).isLessThan(decimal("10.01"));
		assertThat(result.getPoints().get(236).getMinute()).isEqualTo(DATE.atTime(14, 57));
		assertThat(IntradayVwapRule.publishable(DATE.atTime(14, 56), DATE.atTime(14, 56, 45))).isTrue();
		assertThat(IntradayVwapRule.publishable(DATE.atTime(14, 57), DATE.atTime(14, 57))).isFalse();
	}

	@Test
	void missingBenchmarkRemainsUnknownAndLateCardsCannotTriggerInPast() {
		LocalDateTime cutoff = DATE.atTime(14, 58);
		var rows = fixture(cutoff);
		rows.values().forEach(value -> value.remove(INDEX));
		assertThat(evaluate(plan(), rows, cutoff).getReason()).isEqualTo("PEER_OR_BENCHMARK_GAP");
		var late = new IntradayVwapRule.Plan(DATE, DATE.atTime(9, 46, 2), STOCK, PEERS, INDEX, decimal("3000"));
		assertThat(evaluate(late, fixture(DATE.atTime(9, 46)), DATE.atTime(9, 46)).getReason()).isEqualTo("WATCHING");
	}

	@Test
	void validatesProviderClosingTimestampAndSharesYuan() {
		ObjectMapper mapper = new ObjectMapper();
		var raw = mapper.createObjectNode().put("ts_code", STOCK).put("trade_time", DATE + " 09:31:00")
				.put("open", 10).put("high", 12).put("low", 9).put("close", 11).put("vol", 100).put("amount", 1100);
		var captured = DATE.atTime(9, 31, 5);
		var minute = TushareIntradaySource.minute(DATE, captured, Set.of(STOCK), "stk_mins", raw);
		assertThat(minute.getAmount().divide(minute.getVolume())).isEqualByComparingTo("11");
		assertThat(TushareIntradaySource.minute(DATE, captured.minusSeconds(6), Set.of(STOCK), "stk_mins", raw)).isNull();
		raw.put("trade_time", DATE + " 09:30:00");
		assertThat(TushareIntradaySource.minute(DATE, captured, Set.of(STOCK), "stk_mins", raw)).isNull();
	}

	static IntradayVwapRule.Plan plan() {
		return new IntradayVwapRule.Plan(DATE, DATE.atTime(8, 30), STOCK, PEERS, INDEX, decimal("3000"));
	}

	static Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> fixture(LocalDateTime cutoff) {
		Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> rows = new HashMap<>();
		for (LocalDateTime minute : minutes(DATE, cutoff)) {
			Map<String, IntradayVwapRule.Quote> bars = new HashMap<>();
			PEERS.keySet().forEach(code -> bars.put(code, quote(code, "10.3", "10.2", "10.3", "1030")));
			bars.put(INDEX, quote(INDEX, "3003", "3000", "3001", "300100"));
			IntradayVwapRule.Quote stock = quote(STOCK, "10.20", "10", "10.1", "1000");
			if (minute.equals(DATE.atTime(9, 45))) {
				stock = quote(STOCK, "10.04", "9.98", "10.01", "1000");
			}
			if (minute.equals(DATE.atTime(9, 46))) {
				stock = quote(STOCK, "10.15", "10.0", "10.12", "1000");
			}
			bars.put(STOCK, stock);
			rows.put(minute, bars);
		}
		return rows;
	}

	static IntradayVwapRule.Quote quote(String code, String high, String low, String close, String amount) {
		return new IntradayVwapRule.Quote(code, decimal(high), decimal(low), decimal(close), decimal("100"), decimal(amount));
	}

	static BigDecimal decimal(String value) {
		return new BigDecimal(value);
	}

}
