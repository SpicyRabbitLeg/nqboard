package com.mx.nqboard.factor.service.impl;

import lombok.Value;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @author SpicyRabbitLeg
 */
final class IntradayVwapRule {

	static final String PATTERN = "SECTOR_FIRST_VWAP_V1";
	static final LocalTime FIRST = LocalTime.of(9, 31);
	static final LocalTime FIRST_SETUP = LocalTime.of(9, 45);
	static final LocalTime MORNING_END = LocalTime.of(11, 30);
	static final LocalTime AFTERNOON = LocalTime.of(13, 1);
	static final LocalTime LAST = LocalTime.of(14, 57);
	static final long GRACE_SECONDS = 45;
	static final int WINDOW = 5;
	static final BigDecimal BAND = new BigDecimal("0.003");
	private static final BigDecimal TWO = BigDecimal.valueOf(2);

	private IntradayVwapRule() {
	}

	static boolean closedSessionMinute(LocalDateTime time) {
		LocalTime minute = time.toLocalTime();
		return minute.getSecond() == 0 && minute.getNano() == 0
				&& (!minute.isBefore(FIRST) && !minute.isAfter(MORNING_END)
				|| !minute.isBefore(AFTERNOON) && !minute.isAfter(LAST));
	}

	static List<LocalDateTime> minutes(LocalDate date, LocalDateTime cutoff) {
		List<LocalDateTime> minutes = new ArrayList<>();
		for (LocalDateTime minute = date.atTime(FIRST); !minute.isAfter(cutoff) && !minute.toLocalTime().isAfter(LAST);
				minute = minute.toLocalTime().equals(MORNING_END) ? date.atTime(AFTERNOON) : minute.plusMinutes(1)) {
			minutes.add(minute);
		}
		return minutes;
	}

	static boolean publishable(LocalDateTime minute, LocalDateTime received) {
		return received.isBefore(minute.toLocalDate().atTime(LAST))
				&& !received.isAfter(minute.plusSeconds(GRACE_SECONDS));
	}

	static Result evaluate(Plan plan, Map<LocalDateTime, Map<String, Quote>> observations, LocalDateTime cutoff) {
		List<Point> points = new ArrayList<>();
		BigDecimal volume = BigDecimal.ZERO;
		BigDecimal amount = BigDecimal.ZERO;
		BigDecimal pullbackLow = null;
		LocalDateTime pullbackMinute = null;
		int pullbackAge = 0;
		Quote previous = null;
		BigDecimal previousVwap = null;
		boolean missingStrength = false;
		for (LocalDateTime minute : minutes(plan.getDate(), cutoff)) {
			Map<String, Quote> rows = observations.getOrDefault(minute, Map.of());
			Quote stock = rows.get(plan.getCode());
			boolean setupAllowed = !minute.toLocalTime().isBefore(FIRST_SETUP) && !minute.isBefore(plan.getEligibleFrom());
			Strength strength = strength(plan, rows);
			boolean requiredDataMissing = stock == null || setupAllowed && !strength.isUsable();
			if (requiredDataMissing && cutoff.isBefore(minute.plusSeconds(GRACE_SECONDS))) {
				return new Result("WAITING_MINUTE", minute, null, pullbackMinute, pullbackLow, null, points);
			}

			if (stock == null) {
				points.add(new Point(minute, null, null, null, true));
				return new Result("STOCK_MINUTE_GAP", minute, null, pullbackMinute, pullbackLow, strength, points);
			}
			missingStrength |= setupAllowed && !strength.isUsable();
			volume = volume.add(stock.getVolume());
			amount = amount.add(stock.getAmount());
			BigDecimal vwap = volume.signum() == 0 ? null : amount.divide(volume, MathContext.DECIMAL128);
			points.add(new Point(minute, stock.getClose(), vwap, stock.getId(), requiredDataMissing));
			if (setupAllowed && vwap != null) {
				if (pullbackLow != null) {
					++pullbackAge;
					if (!strength.isUsable()) {
						return new Result("WINDOW_DATA_GAP", minute, null, pullbackMinute, pullbackLow, strength, points);
					}
					boolean traded = stock.getVolume().signum() > 0;
					if ((traded && stock.getLow().compareTo(pullbackLow) < 0) || !strength.isStrong()) {
						return new Result("PULLBACK_INVALIDATED", minute, null, pullbackMinute, pullbackLow, strength, points);
					}
					if (traded && stock.getClose().compareTo(vwap) > 0 && stock.getClose().compareTo(previous.getHigh()) > 0) {
						return new Result("TRIGGERED", minute, stock.getClose(), pullbackMinute, pullbackLow, strength, points);
					}
					if (pullbackAge == WINDOW) {
						return new Result("WINDOW_EXPIRED", minute, null, pullbackMinute, pullbackLow, strength, points);
					}
				}
				else if (strength.isStrong() && stock.getVolume().signum() > 0 && previousVwap != null
						&& previous.getVolume().signum() > 0
						&& previous.getClose().compareTo(previousVwap) > 0
						&& stock.getClose().subtract(vwap).abs().compareTo(vwap.multiply(BAND)) <= 0) {
					pullbackMinute = minute;
					pullbackLow = stock.getLow();
				}
			}
			previous = stock;
			previousVwap = vwap;
		}
		boolean expired = !cutoff.isBefore(plan.getDate().atTime(LAST).plusSeconds(GRACE_SECONDS));
		String reason = expired ? missingStrength ? "PEER_OR_BENCHMARK_GAP" : "SESSION_ENDED"
				: pullbackLow == null ? "WATCHING" : "PULLBACK";
		return new Result(reason,
				null, null, pullbackMinute, pullbackLow, null, points);
	}

	static Strength strength(Plan plan, Map<String, Quote> rows) {
		Map<String, BigDecimal> returns = new HashMap<>();
		Map<String, String> references = new HashMap<>();
		plan.getPeers().forEach((code, baseline) -> {
			Quote quote = rows.get(code);
			if (quote != null && quote.getVolume().signum() > 0) {
				returns.put(code, change(quote.getClose(), baseline));
				references.put(code, quote.getId());
			}
		});
		Quote index = rows.get(plan.getBenchmarkCode());
		BigDecimal benchmark = index == null || plan.getBenchmarkClose() == null
				? null : change(index.getClose(), plan.getBenchmarkClose());
		int count = returns.size();
		int positive = (int) returns.values().stream().filter(value -> value.signum() > 0).count();
		List<BigDecimal> ordered = returns.values().stream().sorted().toList();
		BigDecimal median = count == 0 ? null : ordered.get(count / 2).add(ordered.get((count - 1) / 2)).divide(TWO);
		boolean usable = count >= 3 && count * 5 >= plan.getPeers().size() * 4 && benchmark != null;
		return new Strength(usable, usable && positive * 2 > count && median.compareTo(benchmark) > 0,
				count, plan.getPeers().size(), positive, median, benchmark, returns, references,
				index == null ? null : index.getId());
	}

	private static BigDecimal change(BigDecimal close, BigDecimal baseline) {
		return close.divide(baseline, MathContext.DECIMAL128).subtract(BigDecimal.ONE);
	}

	@Value
	static class Plan {
		LocalDate date;
		LocalDateTime eligibleFrom;
		String code;
		Map<String, BigDecimal> peers;
		String benchmarkCode;
		BigDecimal benchmarkClose;
	}

	@Value
	static class Quote {
		String id;
		BigDecimal high;
		BigDecimal low;
		BigDecimal close;
		BigDecimal volume;
		BigDecimal amount;
	}

	@Value
	static class Point {
		LocalDateTime minute;
		BigDecimal close;
		BigDecimal vwap;
		String barId;
		boolean gap;
	}

	@Value
	static class Strength {
		boolean usable;
		boolean strong;
		int valid;
		int total;
		int positive;
		BigDecimal median;
		BigDecimal benchmark;
		Map<String, BigDecimal> peerReturns;
		Map<String, String> barIds;
		String benchmarkBarId;
	}

	@Value
	static class Result {
		String reason;
		LocalDateTime minute;
		BigDecimal price;
		LocalDateTime pullbackMinute;
		BigDecimal pullbackLow;
		Strength strength;
		List<Point> points;
	}

}
