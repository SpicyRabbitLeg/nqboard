package com.mx.nqboard.factor.service.impl;

import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.mx.nqboard.factor.api.enums.IngestDataset.ADJ_FACTOR;
import static com.mx.nqboard.factor.api.enums.IngestDataset.DAILY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.INDEX_DAILY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.RISK_WARNING;
import static com.mx.nqboard.factor.api.enums.IngestDataset.SECTOR_MEMBER;
import static com.mx.nqboard.factor.api.enums.IngestDataset.SECURITY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.STK_LIMIT;
import static com.mx.nqboard.factor.service.impl.DailySelectionEngine.LOOKBACK;
import static com.mx.nqboard.factor.service.impl.DailySelectionEngine.MIN_LISTED_DAYS;
import static com.mx.nqboard.factor.service.impl.FactorDailyDataStore.number;

/**
 * @author SpicyRabbitLeg
 */
@Component
@RequiredArgsConstructor
public class DailyResearchInputs {

	private static final BigDecimal NO_LIMIT_SENTINEL = new BigDecimal("999999");
	private static final BigDecimal MIDPOINT = new BigDecimal("0.5");
	private static final List<IngestDataset> STRATEGY_INPUTS = List.of(DAILY, SECURITY, RISK_WARNING, SECTOR_MEMBER, STK_LIMIT);
	private final FactorDailyDataStore store;
	private final DailySelectionEngine engine;

	Session open(LocalDate from, LocalDate to, LocalDateTime cutoff) {
		return new Session(store.calendar(from.minusDays(150), to.plusDays(40), cutoff), cutoff);
	}

	class Session {

		private final FactorDailyDataStore.Calendar calendar;
		private final LocalDateTime cutoff;
		private final Map<LocalDate, Map<String, FactorDailyDataStore.Bar>> barCache = new LinkedHashMap<>();
		private final Map<LocalDate, TradeDay> tradeCache = new LinkedHashMap<>();
		private final Map<String, String> inputIds = new LinkedHashMap<>();

		Session(FactorDailyDataStore.Calendar calendar, LocalDateTime cutoff) {
			this.calendar = calendar;
			this.cutoff = cutoff;
		}

		FactorDailyDataStore.Calendar calendar() {
			return calendar;
		}

		Map<String, String> manifest() {
			return inputIds;
		}

		DailySelectionEngine.Result select(SnapshotEntity snapshot) {
			LocalDate day = snapshot.getTradeDate();
			if (!snapshot.getTargetDate().equals(calendar.next(day))) {
				return DailySelectionEngine.pending("CALENDAR_TARGET_UNAVAILABLE", Map.of());
			}
			Map<IngestDataset, IngestSliceEntity> frozen = store.snapshotInputs(snapshot.getId());
			if (STRATEGY_INPUTS.stream().anyMatch(dataset -> !frozen.containsKey(dataset))) {
				return DailySelectionEngine.pending("SNAPSHOT_INPUT_MISSING", Map.of());
			}
			List<LocalDate> preceding = calendar.before(day, MIN_LISTED_DAYS);
			if (preceding.size() < MIN_LISTED_DAYS - 1) {
				return DailySelectionEngine.pending("CALENDAR_PREHEAT_INCOMPLETE", Map.of());
			}
			List<Map<String, FactorDailyDataStore.Bar>> history = new ArrayList<>();
			for (LocalDate earlier : preceding) {
				Map<String, FactorDailyDataStore.Bar> bars = historicalBars(earlier);
				if (bars == null) {
					break;
				}
				history.add(bars);
			}
			if (history.size() < LOOKBACK) {
				return DailySelectionEngine.pending("DAILY_PREHEAT_INCOMPLETE", Map.of("availableDays", history.size()));
			}
			LocalDate yesterday = preceding.get(0);
			Map<String, BigDecimal> priorReturn = priorReturns(yesterday, history.get(0));
			if (priorReturn.isEmpty()) {
				return DailySelectionEngine.pending("PRIOR_MARKET_STATE_UNAVAILABLE", Map.of());
			}
			Map<String, FactorDailyDataStore.Bar> bars = store.bars(remember(frozen.get(DAILY)));
			Map<String, FactorDailyDataStore.Row> security = load(frozen.get(SECURITY));
			Map<String, FactorDailyDataStore.Row> risks = load(frozen.get(RISK_WARNING));
			Map<String, FactorDailyDataStore.Row> limits = load(frozen.get(STK_LIMIT));
			Map<String, String> sectorNames = new HashMap<>();
			Map<String, List<String>> assigned = new HashMap<>();
			for (var row : load(frozen.get(SECTOR_MEMBER)).values()) {
				String industry = row.getPayload().path("l1_code").asText();
				String stock = row.getPayload().path("ts_code").asText();
				if (!industry.isBlank() && !stock.isBlank()) {
					sectorNames.putIfAbsent(industry, row.getPayload().path("l1_name").asText(industry));
					assigned.computeIfAbsent(stock, ignored -> new ArrayList<>()).add(industry);
				}
			}
			LocalDate listingCutoff = preceding.get(MIN_LISTED_DAYS - 2);
			List<DailySelectionEngine.Stock> stocks = security.entrySet().stream().filter(entry -> main(entry.getValue()))
					.map(entry -> makeStock(entry.getKey(), entry.getValue(),
							assigned.getOrDefault(entry.getKey(), List.of()).stream().distinct().sorted().toList(),
							bars.get(entry.getKey()), risks.get(entry.getKey()), limits.get(entry.getKey()),
							frozen.get(RISK_WARNING), listingCutoff, history)).toList();
			return engine.evaluate(stocks, priorReturn, sectorNames);
		}

		private Map<String, BigDecimal> priorReturns(LocalDate date, Map<String, FactorDailyDataStore.Bar> bars) {
			IngestSliceEntity securitySlice = frozenOrLatest(date, SECURITY);
			IngestSliceEntity riskSlice = frozenOrLatest(date, RISK_WARNING);
			if (securitySlice == null || riskSlice == null) {
				return Map.of();
			}
			Map<String, FactorDailyDataStore.Row> risks = load(riskSlice);
			Map<String, BigDecimal> returns = new HashMap<>();
			load(securitySlice).forEach((code, security) -> {
				FactorDailyDataStore.Bar bar = bars.get(code);
				if (main(security) && unavailable(security, bar, risks.get(code), riskSlice) == null) {
					returns.put(code, dailyReturn(bar));
				}
			});
			return returns;
		}

		TradeDay trade(LocalDate date) {
			if (tradeCache.containsKey(date)) {
				return tradeCache.get(date);
			}
			Map<String, FactorDailyDataStore.Bar> bars = historicalBars(date);
			IngestSliceEntity limit = frozenOrLatest(date, STK_LIMIT);
			IngestSliceEntity adjusted = frozenOrLatest(date, ADJ_FACTOR);
			FactorDailyDataStore.Row benchmark = load(frozenOrLatest(date, INDEX_DAILY)).get("000001.SH");
			TradeDay result = new TradeDay(bars != null && limit != null && adjusted != null,
					bars == null ? Map.of() : bars, load(limit), load(adjusted), number(benchmark, "open"),
					number(benchmark, "close"));
			cache(tradeCache, date, result, 4);
			return result;
		}

		Map<String, FactorDailyDataStore.Row> actions(LocalDate date) {
			return load(store.input(date, IngestDataset.CORPORATE_ACTION, cutoff));
		}

		private Map<String, FactorDailyDataStore.Bar> historicalBars(LocalDate date) {
			if (!barCache.containsKey(date)) {
				IngestSliceEntity slice = store.dailyInput(date, cutoff);
				cache(barCache, date, slice == null ? null : store.bars(remember(slice)), 72);
			}
			return barCache.get(date);
		}

		private IngestSliceEntity frozenOrLatest(LocalDate date, IngestDataset dataset) {
			SnapshotEntity frozen = store.snapshot(date, cutoff);
			IngestSliceEntity slice = frozen == null ? null : store.snapshotInputs(frozen.getId()).get(dataset);
			return slice == null ? store.input(date, dataset, cutoff) : slice;
		}

		private Map<String, FactorDailyDataStore.Row> load(IngestSliceEntity slice) {
			return store.rows(remember(slice));
		}

		private IngestSliceEntity remember(IngestSliceEntity slice) {
			if (slice != null) {
				inputIds.putIfAbsent(slice.getTradeDate() + ":" + slice.getDataset(), slice.getId().toString());
			}
			return slice;
		}
	}

	private static <T> void cache(Map<LocalDate, T> cache, LocalDate date, T value, int capacity) {
		cache.put(date, value);
		if (cache.size() > capacity) {
			cache.remove(cache.keySet().iterator().next());
		}
	}

	private static DailySelectionEngine.Stock makeStock(String code, FactorDailyDataStore.Row security,
			List<String> industries, FactorDailyDataStore.Bar bar, FactorDailyDataStore.Row risk,
			FactorDailyDataStore.Row limit, IngestSliceEntity riskSlice, LocalDate listingCutoff,
			List<Map<String, FactorDailyDataStore.Bar>> history) {
		BigDecimal upper = number(limit, "up_limit");
		BigDecimal lower = number(limit, "down_limit");
		boolean limited = validLimits(upper, lower);
		String reason = unavailable(security, bar, risk, riskSlice);
		LocalDate listed = parseDate(security.getPayload().path("list_date").asText());
		BigDecimal averageAmount = averageAmount(code, history);
		BigDecimal multiple = averageAmount == null || bar == null || !positive(bar.getAmount()) ? null
				: bar.getAmount().divide(averageAmount, MathContext.DECIMAL64);
		boolean down = limited && bar != null && bar.getClose() != null && bar.getClose().compareTo(lower) == 0;
		boolean onePrice = bar != null && bar.getHigh() != null && bar.getLow() != null
				&& bar.getHigh().compareTo(bar.getLow()) == 0;
		boolean locked = limited && onePrice && (bar.getHigh().compareTo(lower) == 0 || bar.getHigh().compareTo(upper) == 0);
		return new DailySelectionEngine.Stock(code, security.getPayload().path("name").asText(), industries, reason,
				listed != null && !listed.isAfter(listingCutoff), limited, down, locked,
				reason == null ? dailyReturn(bar) : null, multiple, averageAmount, closePosition(bar));
	}

	private static BigDecimal averageAmount(String code, List<Map<String, FactorDailyDataStore.Bar>> days) {
		BigDecimal total = BigDecimal.ZERO;
		int count = 0;
		for (Map<String, FactorDailyDataStore.Bar> day : days) {
			FactorDailyDataStore.Bar bar = day.get(code);
			if (bar != null && positive(bar.getAmount())) {
				total = total.add(bar.getAmount());
				if (++count == LOOKBACK) {
					return DailySelectionEngine.divide(total, LOOKBACK);
				}
			}
		}
		return null;
	}

	private static String unavailable(FactorDailyDataStore.Row security, FactorDailyDataStore.Bar bar,
									  FactorDailyDataStore.Row risk, IngestSliceEntity riskSlice) {
		if (!"LISTED".equals(security.getPayload().path("listing_status").asText())) {
			return "LISTING_STATUS_UNKNOWN";
		}
		if (risk == null && FactorSourceCollector.NAME_HISTORY.equals(riskSlice.getSource())) {
			return "RISK_STATUS_UNKNOWN";
		}
		if (risk != null && risk.getPayload().path("risk_warning").asBoolean()) {
			return "RISK_WARNING";
		}
		return bar == null ? "SUSPENDED_OR_NO_BAR" : dailyReturn(bar) == null ? "INVALID_BAR" : null;
	}

	private static boolean main(FactorDailyDataStore.Row security) {
		return "主板".equals(security.getPayload().path("market").asText());
	}

	private static LocalDate parseDate(String value) {
		try {
			return LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE);
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	private static BigDecimal dailyReturn(FactorDailyDataStore.Bar bar) {
		return positive(bar.getClose()) && positive(bar.getPrevious())
				? bar.getClose().divide(bar.getPrevious(), MathContext.DECIMAL64).subtract(BigDecimal.ONE) : null;
	}

	private static BigDecimal closePosition(FactorDailyDataStore.Bar bar) {
		if (bar == null || !positive(bar.getHigh()) || !positive(bar.getLow()) || !positive(bar.getClose())
				|| bar.getHigh().compareTo(bar.getLow()) < 0) {
			return null;
		}
		BigDecimal range = bar.getHigh().subtract(bar.getLow());
		return range.signum() == 0 ? MIDPOINT : bar.getClose().subtract(bar.getLow()).divide(range, MathContext.DECIMAL64);
	}

	static boolean positive(BigDecimal number) {
		return number != null && number.signum() > 0;
	}

	static boolean validLimits(BigDecimal upper, BigDecimal lower) {
		return positive(upper) && positive(lower) && upper.compareTo(lower) > 0 && upper.compareTo(NO_LIMIT_SENTINEL) < 0;
	}

	@Value
	static class TradeDay {
		boolean complete;
		Map<String, FactorDailyDataStore.Bar> bars;
		Map<String, FactorDailyDataStore.Row> limits;
		Map<String, FactorDailyDataStore.Row> adjusted;
		BigDecimal benchmarkOpen;
		BigDecimal benchmarkClose;

		BigDecimal upper(String code) {
			return number(limits.get(code), "up_limit");
		}

		BigDecimal lower(String code) {
			return number(limits.get(code), "down_limit");
		}

		BigDecimal factor(String code) {
			return number(adjusted.get(code), "adj_factor");
		}
	}

}
