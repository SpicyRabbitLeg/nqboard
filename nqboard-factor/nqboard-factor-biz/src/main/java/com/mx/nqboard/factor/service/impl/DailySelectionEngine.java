package com.mx.nqboard.factor.service.impl;

import lombok.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static java.math.BigDecimal.ZERO;
import static java.util.Comparator.nullsLast;
import static java.util.Comparator.reverseOrder;

/**
 * @author SpicyRabbitLeg
 */
@Component
public class DailySelectionEngine {

	static final String VERSION = "SW2021_DAILY_V1";
	static final String POOL = "SH_SZ_MAIN_BOARD";
	static final LocalDate FIRST_SELECTION_DATE = LocalDate.of(2022, 1, 4);
	static final BigDecimal MIN_INDUSTRY_COVERAGE = new BigDecimal("0.98");
	static final BigDecimal MIN_AMOUNT = new BigDecimal("50000000");
	static final int LOOKBACK = 20;
	static final int MIN_LISTED_DAYS = 60;
	private static final int INDUSTRIES = 4;
	private static final int PER_INDUSTRY = 2;
	private static final String STOCK = "STOCK";
	private static final String SECTOR = "SECTOR";

	Result evaluate(List<Stock> stocks, Map<String, BigDecimal> priorReturns, Map<String, String> industryNames) {
		Map<String, Object> market = new LinkedHashMap<>();
		long mapped = stocks.stream().filter(stock -> !stock.getIndustries().isEmpty()).count();
		BigDecimal coverage = stocks.isEmpty() ? ZERO : divide(BigDecimal.valueOf(mapped), stocks.size());
		market.put("industryCoverage", coverage);
		market.put("poolSize", stocks.size());
		market.put("industryCoverageThreshold", MIN_INDUSTRY_COVERAGE);
		if (coverage.compareTo(MIN_INDUSTRY_COVERAGE) < 0) {
			return pending("INDUSTRY_COVERAGE_BELOW_98_PERCENT", market);
		}

		List<Stock> tradable = stocks.stream().filter(Stock::isOrdinary).filter(stock -> stock.getReturnRate() != null)
				.toList();
		Map<String, BigDecimal> today = new HashMap<>();
		tradable.forEach(stock -> today.put(stock.getCode(), stock.getReturnRate()));
		List<String> strongest = priorReturns.entrySet().stream()
				.sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
				.limit((priorReturns.size() + 9L) / 10L).map(Map.Entry::getKey).toList();
		BigDecimal momentum = median(strongest.stream().filter(today::containsKey).map(today::get).toList());
		long validLimits = tradable.stream().filter(Stock::isLimited).count();
		if (tradable.isEmpty() || validLimits == 0 || momentum == null) {
			return pending("MARKET_GATE_INPUT_MISSING", market);
		}
		BigDecimal breadth = divide(BigDecimal.valueOf(tradable.stream()
				.filter(stock -> stock.getReturnRate().signum() > 0).count()), tradable.size());
		BigDecimal downLimit = divide(BigDecimal.valueOf(tradable.stream().filter(Stock::isAtDownLimit).count()), validLimits);
		String gate = breadth.compareTo(new BigDecimal("0.35")) < 0 || downLimit.compareTo(new BigDecimal("0.03")) >= 0
				? "CLOSED" : breadth.compareTo(new BigDecimal("0.50")) < 0 || momentum.signum() < 0 ? "TIGHT" : "NORMAL";
		int capacity = "CLOSED".equals(gate) ? 0 : "TIGHT".equals(gate) ? 4 : 8;
		market.put("breadth", breadth);
		market.put("downLimitRatio", downLimit);
		market.put("priorLeaderMedian", momentum);
		market.put("priorLeaderCount", strongest.size());
		market.put("gateSize", tradable.size());
		market.put("capacity", capacity);
		market.put("gateThresholds", Map.of("closeBreadthBelow", "0.35", "closeLimitDownAtLeast", "0.03",
				"tightenBreadthBelow", "0.50", "tightenPriorLeaderReturnBelow", "0"));
		market.put("sectorLimit", INDUSTRIES);
		market.put("perSectorLimit", PER_INDUSTRY);
		market.put("amountLookback", LOOKBACK);
		market.put("minAverageAmount", MIN_AMOUNT);
		market.put("minListedDays", MIN_LISTED_DAYS);
		market.put("sectorWeights", List.of("0.40", "0.35", "0.25"));
		market.put("stockWeights", List.of("0.45", "0.30", "0.25"));

		Map<String, List<Stock>> members = new HashMap<>();
		industryNames.keySet().forEach(code -> members.put(code, new ArrayList<>()));
		stocks.forEach(stock -> stock.getIndustries()
				.forEach(code -> members.computeIfAbsent(code, ignored -> new ArrayList<>()).add(stock)));
		BigDecimal marketMedian = median(new ArrayList<>(today.values()));
		List<Sector> sectors = sectors(members, marketMedian);
		Map<String, Sector> bySector = new HashMap<>();
		for (int i = 0; i < sectors.size(); i++) {
			Sector sector = sectors.get(i);
			sector.rank = i + 1;
			bySector.put(sector.code, sector);
		}

		List<Rank> rankings = new ArrayList<>();
		for (Sector sector : sectors) {
			sector.detail.put("name", industryNames.getOrDefault(sector.code, sector.code));
			rankings.add(new Rank(SECTOR, sector.code, sector.code, sector.score == null ? "EXCLUDED"
					: sector.rank <= INDUSTRIES ? "SELECTED" : "ELIGIBLE", sector.rank, sector.score, sector.detail));
		}

		Map<String, Map<String, ScoredStock>> sectorScores = new HashMap<>();
		members.forEach((key, values) -> sectorScores.put(key, scoreStocks(values)));
		List<Candidate> candidates = new ArrayList<>();
		List<String> universe = new ArrayList<>();
		for (Stock stock : stocks) {
			String reason = excluded(stock);
			Sector sector = stock.getIndustries().stream().map(bySector::get).filter(s -> s != null)
					.min(Comparator.comparingInt(s -> s.rank)).orElse(null);
			String code = sector == null ? null : sector.code;
			ScoredStock score = code == null ? null : sectorScores.get(code).get(stock.getCode());
			if (reason == null) {
				universe.add(stock.getCode());
			}
			candidates.add(new Candidate(stock, code, score, reason,
					sector != null && sector.score != null && sector.rank <= INDUSTRIES));
		}
		universe.sort(String::compareTo);
		candidates.sort(Comparator.<Candidate, BigDecimal>comparing(c -> c.score == null ? null : c.score.score,
						nullsLast(reverseOrder()))
				.thenComparing(c -> c.stock.getAverageAmount(), nullsLast(reverseOrder()))
				.thenComparing(c -> c.stock.getCode()));

		Map<String, Integer> selectedBySector = new HashMap<>();
		Map<String, List<String>> neighbors = new HashMap<>();
		List<String> selected = new ArrayList<>();
		List<String> nearMiss = new ArrayList<>();
		for (Candidate entry : candidates) {
			if (entry.reason != null || !entry.leadingSector || entry.score == null || capacity == 0) {
				continue;
			}
			int used = selectedBySector.getOrDefault(entry.sector, 0);
			if (used < PER_INDUSTRY && selected.size() < capacity) {
				selected.add(entry.stock.getCode());
				selectedBySector.put(entry.sector, used + 1);
			}
			else {
				neighbors.computeIfAbsent(entry.sector, ignored -> new ArrayList<>()).add(entry.stock.getCode());
			}
		}
		Map<String, String> paired = new LinkedHashMap<>();
		Map<String, Integer> consumed = new HashMap<>();
		Map<String, Candidate> byStock = new HashMap<>();
		candidates.forEach(c -> byStock.put(c.stock.getCode(), c));
		for (String code : selected) {
			String sector = byStock.get(code).sector;
			List<String> substitutes = neighbors.getOrDefault(sector, List.of());
			int index = consumed.getOrDefault(sector, 0);
			if (index < substitutes.size()) {
				String match = substitutes.get(index);
				nearMiss.add(match);
				paired.put(code, match);
				consumed.put(sector, index + 1);
			}
		}
		market.put("paired", paired);
		market.put("universeSize", universe.size());
		market.put("unpaired", selected.size() - nearMiss.size());
		Set<String> chosen = new LinkedHashSet<>(selected);
		Set<String> controls = new LinkedHashSet<>(nearMiss);
		for (int i = 0; i < candidates.size(); i++) {
			Candidate entry = candidates.get(i);
			Stock stock = entry.stock;
			String code = stock.getCode();
			Map<String, Object> detail = new LinkedHashMap<>();
			detail.put("name", stock.getName());
			detail.put("returnRate", stock.getReturnRate());
			detail.put("amountMultiple", stock.getAmountMultiple());
			detail.put("averageAmount", stock.getAverageAmount());
			detail.put("closePosition", stock.getClosePosition());
			detail.put("onePriceLimit", stock.isOnePriceLimit());
			if (entry.score != null) {
				detail.putAll(entry.score.detail);
			}
			String status = entry.reason != null ? "EXCLUDED" : chosen.contains(code) ? "SELECTED"
					: controls.contains(code) ? "NEAR_MISS" : "ELIGIBLE";
			String reason = entry.reason != null ? entry.reason : chosen.contains(code) ? "SELECTED_BY_RANK"
					: controls.contains(code) ? "MATCHED_SAME_SECTOR" : capacity == 0 ? "GATE_CLOSED"
					: !entry.leadingSector ? "SECTOR_OUTSIDE_TOP_FOUR" : "CAPACITY";
			detail.put("reason", reason);
			rankings.add(new Rank(STOCK, code, entry.sector, status, i + 1,
					entry.score == null ? null : entry.score.score, detail));
		}
		String reason = capacity == 0 ? "GATE_CLOSED" : selected.isEmpty() ? "NO_QUALIFIED_CANDIDATES" : null;
		return new Result(true, gate, reason, capacity, selected, nearMiss, universe, rankings, market);
	}

	private List<Sector> sectors(Map<String, List<Stock>> members, BigDecimal marketMedian) {
		List<Sector> result = new ArrayList<>();
		members.forEach((key, group) -> {
			List<Stock> effective = group.stream().filter(Stock::isOrdinary)
					.filter(s -> s.getReturnRate() != null && s.getAmountMultiple() != null).toList();
			Map<String, Object> detail = new LinkedHashMap<>();
			detail.put("memberCount", group.size());
			detail.put("effectiveCount", effective.size());
			detail.put("coverage", group.isEmpty() ? ZERO : divide(BigDecimal.valueOf(effective.size()), group.size()));
			Sector sector = new Sector(key, detail);
			if (effective.size() >= 5 && effective.size() * 5L >= group.size() * 4L) {
				sector.relative = median(effective.stream().map(Stock::getReturnRate).toList()).subtract(marketMedian);
				sector.breadth = divide(BigDecimal.valueOf(effective.stream()
						.filter(s -> s.getReturnRate().signum() > 0).count()), effective.size());
				sector.amount = median(effective.stream().map(Stock::getAmountMultiple).toList());
				detail.put("relativeReturn", sector.relative);
				detail.put("breadth", sector.breadth);
				detail.put("medianAmountMultiple", sector.amount);
			}
			else {
				detail.put("reason", "SECTOR_COVERAGE_OR_MEMBER_COUNT");
			}
			result.add(sector);
		});
		List<Sector> valid = result.stream().filter(s -> s.relative != null).toList();
		Map<Sector, BigDecimal> relative = percentiles(valid, s -> s.relative);
		Map<Sector, BigDecimal> breadth = percentiles(valid, s -> s.breadth);
		Map<Sector, BigDecimal> amount = percentiles(valid, s -> s.amount);
		for (Sector sector : valid) {
			sector.detail.put("relativePercentile", relative.get(sector));
			sector.detail.put("breadthPercentile", breadth.get(sector));
			sector.detail.put("amountPercentile", amount.get(sector));
			sector.score = weight(relative.get(sector), breadth.get(sector), amount.get(sector), 40, 35, 25);
		}
		result.sort(Comparator.<Sector, BigDecimal>comparing(s -> s.score, nullsLast(reverseOrder()))
				.thenComparing(s -> s.code));
		return result;
	}

	private Map<String, ScoredStock> scoreStocks(List<Stock> all) {
		List<Stock> stocks = all.stream().filter(s -> excluded(s) == null).toList();
		List<Stock> byReturn = stocks.stream().sorted(Comparator.comparing(Stock::getReturnRate)
				.thenComparing(Stock::getCode)).toList();
		Map<Stock, BigDecimal> relative = new HashMap<>();
		for (int i = 0; i < byReturn.size(); i++) {
			Stock stock = byReturn.get(i);
			int size = byReturn.size() - 1;
			BigDecimal median = size == 0 ? stock.getReturnRate() : middleWithout(byReturn, i, size);
			relative.put(stock, stock.getReturnRate().subtract(median));
		}
		Map<Stock, BigDecimal> first = percentiles(stocks, relative::get);
		Map<Stock, BigDecimal> second = percentiles(stocks, Stock::getAmountMultiple);
		Map<Stock, BigDecimal> third = percentiles(stocks, Stock::getClosePosition);
		Map<String, ScoredStock> scored = new HashMap<>();
		for (Stock stock : stocks) {
			Map<String, Object> detail = Map.of("relativeStrength", relative.get(stock), "relativePercentile",
					first.get(stock), "amountPercentile", second.get(stock), "closePercentile", third.get(stock));
			scored.put(stock.getCode(), new ScoredStock(weight(first.get(stock), second.get(stock),
					third.get(stock), 45, 30, 25), detail));
		}
		return scored;
	}

	private static BigDecimal middleWithout(List<Stock> sorted, int excluded, int size) {
		int left = (size - 1) / 2;
		int right = size / 2;
		BigDecimal low = sorted.get(left >= excluded ? left + 1 : left).getReturnRate();
		BigDecimal high = sorted.get(right >= excluded ? right + 1 : right).getReturnRate();
		return divide(low.add(high), 2);
	}

	private static String excluded(Stock stock) {
		if (!stock.isOrdinary()) return stock.getUnavailableReason();
		if (stock.getIndustries().isEmpty()) return "INDUSTRY_UNKNOWN";
		if (!stock.isLimited()) return "NO_VALID_PRICE_LIMIT";
		if (!stock.isListedLongEnough()) return "LISTED_UNDER_60_DAYS";
		if (stock.getAverageAmount() == null) return "INSUFFICIENT_AMOUNT_HISTORY";
		if (stock.getAverageAmount().compareTo(MIN_AMOUNT) < 0) return "AVERAGE_AMOUNT_TOO_LOW";
		return stock.getReturnRate() == null || stock.getClosePosition() == null ? "INVALID_BAR" : null;
	}

	private static BigDecimal weight(BigDecimal a, BigDecimal b, BigDecimal c, int x, int y, int z) {
		return divide(a.multiply(BigDecimal.valueOf(x)).add(b.multiply(BigDecimal.valueOf(y)))
				.add(c.multiply(BigDecimal.valueOf(z))), 100);
	}

	static <T> Map<T, BigDecimal> percentiles(List<T> items, Function<T, BigDecimal> value) {
		List<T> ordered = items.stream().sorted(Comparator.comparing(value)).toList();
		Map<T, BigDecimal> result = new HashMap<>();
		for (int left = 0; left < ordered.size(); ) {
			int right = left + 1;
			while (right < ordered.size() && value.apply(ordered.get(left)).compareTo(value.apply(ordered.get(right))) == 0) {
				right++;
			}
			BigDecimal percentile = ordered.size() == 1 ? new BigDecimal("0.5")
					: divide(BigDecimal.valueOf(left + (long) right - 1), 2L * (ordered.size() - 1));
			for (int index = left; index < right; index++) {
				result.put(ordered.get(index), percentile);
			}
			left = right;
		}
		return result;
	}

	static BigDecimal median(List<BigDecimal> values) {
		if (values.isEmpty()) return null;
		List<BigDecimal> sorted = values.stream().sorted().toList();
		return divide(sorted.get((sorted.size() - 1) / 2).add(sorted.get(sorted.size() / 2)), 2);
	}

	static BigDecimal divide(BigDecimal value, long divisor) {
		return value.divide(BigDecimal.valueOf(divisor), MathContext.DECIMAL64);
	}

	static Result pending(String reason, Map<String, Object> detail) {
		return new Result(false, "UNKNOWN", reason, 0, List.of(), List.of(), List.of(), List.of(), detail);
	}

	@Value
	static class Stock {
		String code;
		String name;
		List<String> industries;
		String unavailableReason;
		boolean listedLongEnough;
		boolean limited;
		boolean atDownLimit;
		boolean onePriceLimit;
		BigDecimal returnRate;
		BigDecimal amountMultiple;
		BigDecimal averageAmount;
		BigDecimal closePosition;

		boolean isOrdinary() {
			return unavailableReason == null;
		}
	}

	@Value
	static class Result {
		boolean ready;
		String gate;
		String reason;
		int capacity;
		List<String> selected;
		List<String> nearMiss;
		List<String> universe;
		List<Rank> ranks;
		Map<String, Object> detail;
	}

	@Value
	static class Rank {
		String kind;
		String code;
		String sector;
		String status;
		int number;
		BigDecimal score;
		Map<String, Object> detail;
	}

	private static class Sector {
		private final String code;
		private final Map<String, Object> detail;
		private BigDecimal relative;
		private BigDecimal breadth;
		private BigDecimal amount;
		private BigDecimal score;
		private int rank;

		private Sector(String code, Map<String, Object> detail) {
			this.code = code;
			this.detail = detail;
		}
	}

	@Value
	private static class ScoredStock {
		BigDecimal score;
		Map<String, Object> detail;
	}

	@Value
	private static class Candidate {
		Stock stock;
		String sector;
		ScoredStock score;
		String reason;
		boolean leadingSector;
	}

}
