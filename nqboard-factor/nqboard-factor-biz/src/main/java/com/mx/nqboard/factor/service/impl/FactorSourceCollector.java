package com.mx.nqboard.factor.service.impl;

import com.mx.nqboard.factor.utils.FactorHash;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.config.FactorIngestProperties;
import lombok.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;

/**
 * @author SpicyRabbitLeg
 */
@Component
class FactorSourceCollector {

	static final String TUSHARE = "TUSHARE";
	static final String SW2021 = "TUSHARE_SW2021";
	static final String NAME_HISTORY = "TUSHARE_NAME_HISTORY";
	private static final BigDecimal NO_LIMIT_UPPER = new BigDecimal("99999.99");
	private static final List<String> MARKETS = List.of("SSE", "SZSE", "BSE");
	private static final DateTimeFormatter BASIC_DATE = DateTimeFormatter.BASIC_ISO_DATE;

	private final TushareClient client;
	private final FactorIngestProperties properties;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	FactorSourceCollector(TushareClient client, FactorIngestProperties properties, ObjectMapper objectMapper,
						  Clock clock) {
		this.client = client;
		this.properties = properties;
		this.objectMapper = objectMapper;
		this.clock = clock;
	}

	Session session(Runnable heartbeat) {
		return new Session(heartbeat);
	}

	class Session {

		private final Runnable heartbeat;
		private List<ObjectNode> securities;
		private List<ObjectNode> industryRows;
		private Map<String, List<ObjectNode>> nameRows;

		Session(Runnable heartbeat) {
			this.heartbeat = heartbeat;
		}

		Capture collect(IngestDataset dataset, LocalDate date, Map<String, ObjectNode> active,
						Set<String> suspended) {
			try {
				return switch (dataset) {
					case CALENDAR -> calendar(date);
					case SECURITY -> securities(date);
					case SUSPENSION -> suspensions(date);
					case RISK_WARNING -> riskWarnings(date, active);
					case SECTOR_MEMBER -> industries(date, active);
					case DAILY, DAILY_BASIC, ADJ_FACTOR, STK_LIMIT -> daily(dataset, date, active, suspended);
					case INDEX_DAILY -> indices(date);
					case NEWS -> news(date);
					case CORPORATE_ACTION -> corporateActions(date);
					case CLOSE -> throw new IllegalArgumentException("CLOSE is an orchestration dataset");
				};
			}
			catch (TushareClient.SourceFailure ex) {
				return failure(source(dataset), ex.getMessage());
			}
		}

		private Capture calendar(LocalDate date) {
			Capture capture = new Capture(TUSHARE);
			String from = date.minusDays(7).format(BASIC_DATE);
			String to = date.plusDays(35).format(BASIC_DATE);
			for (String market : List.of("SSE", "SZSE")) {
				Map<String, ObjectNode> byDate = new HashMap<>();
				for (ObjectNode row : fetch("trade_cal", Map.of("exchange", market, "start_date", from, "end_date", to),
						"exchange,cal_date,is_open,pretrade_date")) {
					byDate.put(value(row, "cal_date"), row);
				}
				for (LocalDate day = date.minusDays(7); !day.isAfter(date.plusDays(35)); day = day.plusDays(1)) {
					String key = market + ":" + day;
					ObjectNode row = byDate.get(day.format(BASIC_DATE));
					capture.expect();
					if (row == null || !Set.of("0", "1").contains(value(row, "is_open"))) {
						capture.gaps.put(key, "MISSING_CALENDAR_DATE");
						continue;
					}
					capture.add(key, row, row.deepCopy().put("trade_date", day.toString()), null);
				}
			}
			return capture;
		}

		private Capture securities(LocalDate date) {
			if (securities == null) {
				List<ObjectNode> all = new ArrayList<>();
				for (String market : MARKETS) {
					for (String status : List.of("L", "D", "P")) {
						List<ObjectNode> rows = fetch("stock_basic", Map.of("exchange", market, "list_status", status),
								"ts_code,name,market,exchange,list_status,list_date,delist_date");
						if ("L".equals(status) && rows.isEmpty()) {
							throw new TushareClient.SourceFailure("EMPTY_SECURITY_UNIVERSE");
						}
						rows.forEach(row -> row.put("list_status", status));
						all.addAll(rows);
					}
				}
				securities = all;
			}
			Capture result = new Capture(TUSHARE);
			for (ObjectNode row : securities) {
				String code = value(row, "ts_code");
				LocalDate from = date(row, "list_date");
				LocalDate until = date(row, "delist_date");
				if (!code.matches("[0-9]{6}\\.(SH|SZ|BJ)")) {
					continue;
				}
				if (from == null || "D".equals(value(row, "list_status")) && until == null) {
					result.expect();
					result.gaps.put(code, "UNKNOWN_LISTING_INTERVAL");
					continue;
				}
				if (!date.isBefore(from) && (until == null || date.isBefore(until))) {
					result.expect();
					ObjectNode normalized = row.deepCopy().put("trade_date", date.toString());
					normalized.put("listing_status", "P".equals(value(row, "list_status")) ? "UNKNOWN" : "LISTED");
					if ("UNKNOWN".equals(value(normalized, "listing_status"))) {
						result.gaps.put(code, "UNKNOWN_HISTORIC_SUSPENSION");
					}
					if (result.rows.containsKey(code)) {
						result.gaps.put(code, "DUPLICATE_SECURITY_CODE");
					}
					result.add(code, row, normalized, null);
				}
			}
			if (result.rows.isEmpty()) {
				result.gaps.put("SECURITY", "EMPTY_SECURITY_UNIVERSE");
			}
			return result;
		}

		private Capture suspensions(LocalDate date) {
			Capture capture = new Capture(TUSHARE);
			for (ObjectNode row : forDate("suspend_d", date, "ts_code,trade_date,suspend_timing,suspend_type")) {
				String code = value(row, "ts_code");
				String type = value(row, "suspend_type");
				String timing = value(row, "suspend_timing");
				String key = code + ":" + type + ":" + timing;
				capture.expect();
				if (code.isBlank() || !date.equals(date(row, "trade_date"))) {
					capture.gaps.put(key, "INVALID_SUSPENSION");
					continue;
				}
				boolean wholeDay = "S".equals(type) && (timing.isBlank() || "09:30-15:00".equals(timing));
				capture.add(key, row, row.deepCopy().put("suspended_all_day", wholeDay), null);
			}
			return capture;
		}

		private Capture riskWarnings(LocalDate date, Map<String, ObjectNode> active) {
			Capture capture = new Capture(TUSHARE);
			try {
				for (ObjectNode row : forDate("stock_st", date, "ts_code,name,trade_date,type,type_name")) {
					String code = value(row, "ts_code");
					if (!date.equals(date(row, "trade_date")) || code.isBlank()) {
						capture.gaps.put(code, "INVALID_RISK_WARNING");
						continue;
					}
					capture.expect();
					capture.add(code, row, row.deepCopy().put("risk_warning", true), null);
				}
				return capture;
			}
			catch (TushareClient.SourceFailure ex) {
				if (!"PERMISSION_DENIED".equals(ex.getMessage()) || !properties.isNameHistoryFallback()) {
					throw ex;
				}
				return risksFromNameHistory(date, active);
			}
		}

		private Capture risksFromNameHistory(LocalDate date, Map<String, ObjectNode> active) {
			if (nameRows == null) {
				Map<String, List<ObjectNode>> history = new HashMap<>();
				for (ObjectNode row : fetch("namechange", Map.of(), "ts_code,name,start_date,end_date,ann_date,change_reason")) {
					history.computeIfAbsent(value(row, "ts_code"), key -> new ArrayList<>()).add(row);
				}
				if (history.isEmpty()) {
					throw new TushareClient.SourceFailure("EMPTY_NAME_HISTORY");
				}
				nameRows = history;
			}
			Capture capture = new Capture(NAME_HISTORY);
			capture.reconstructed = true;
			capture.error = "ST_LIST_PERMISSION_DENIED_USING_NAME_HISTORY";
			active.forEach((code, security) -> {
				capture.expect();
				List<ObjectNode> history = nameRows.getOrDefault(code, List.of());
				ObjectNode row = history.stream()
						.filter(item -> effectiveName(item, date))
						.max(Comparator.comparing(item -> date(item, "start_date")))
						.orElse(null);
				if (row == null && history.isEmpty()) {
					row = security;
				}
				if (row == null || value(row, "name").isBlank()) {
					capture.gaps.put(code, "UNKNOWN_RISK_STATUS");
					return;
				}
				String name = value(row, "name").strip();
				ObjectNode normalized = objectMapper.createObjectNode().put("ts_code", code)
						.put("trade_date", date.toString()).put("name", name)
						.put("risk_warning", name.startsWith("ST") || name.startsWith("*ST") || name.contains("退市"));
				capture.add(code, row, normalized, null);
			});
			return capture;
		}

		private Capture industries(LocalDate date, Map<String, ObjectNode> active) {
			if (industryRows == null) {
				List<ObjectNode> all = new ArrayList<>();
				List<ObjectNode> sectors = fetch("index_classify", Map.of("level", "L1", "src", "SW2021"),
						"index_code,industry_name");
				if (sectors.isEmpty()) {
					throw new TushareClient.SourceFailure("EMPTY_INDUSTRY_LIST");
				}
				for (ObjectNode sector : sectors) {
					String code = value(sector, "index_code");
					for (String current : List.of("Y", "N")) {
						List<ObjectNode> members = fetch("index_member_all", Map.of("l1_code", code, "is_new", current),
								"l1_code,l1_name,ts_code,in_date,out_date,is_new");
						if ("Y".equals(current) && members.isEmpty()) {
							throw new TushareClient.SourceFailure("EMPTY_INDUSTRY_MEMBERS");
						}
						all.addAll(members);
					}
				}
				industryRows = all;
			}
			Capture result = new Capture(SW2021);
			result.reconstructed = true;
			Set<String> represented = new HashSet<>();
			for (ObjectNode row : industryRows) {
				String code = value(row, "ts_code");
				LocalDate from = date(row, "in_date");
				LocalDate to = date(row, "out_date");
				if (!active.containsKey(code) || from == null || date.isBefore(from)
						|| to != null && !date.isBefore(to)) {
					continue;
				}
				String sector = value(row, "l1_code");
				String key = sector + ":" + code;
				result.expect();
				represented.add(code);
				result.add(key, row, row.deepCopy().put("trade_date", date.toString())
						.put("classification", "SW2021"), null);
			}
			if (represented.isEmpty()) {
				result.gaps.put("SECTOR_MEMBER", "NO_EFFECTIVE_INDUSTRY_MEMBERS");
			}
			return result;
		}

		private Capture daily(IngestDataset dataset, LocalDate date, Map<String, ObjectNode> active,
							  Set<String> suspended) {
			String api = dataset.name().toLowerCase(java.util.Locale.ROOT);
			String fields = switch (dataset) {
				case DAILY -> "ts_code,trade_date,open,high,low,close,pre_close,vol,amount";
				case DAILY_BASIC -> "ts_code,trade_date,turnover_rate,circ_mv";
				case ADJ_FACTOR -> "ts_code,trade_date,adj_factor";
				case STK_LIMIT -> "ts_code,trade_date,up_limit,down_limit";
				default -> throw new IllegalArgumentException("Unsupported daily dataset");
			};
			Capture capture = new Capture(TUSHARE);
			Map<String, ObjectNode> rows = new HashMap<>();
			Set<String> conflicts = new HashSet<>();
			for (ObjectNode row : forDate(api, date, fields)) {
				String code = value(row, "ts_code");
				ObjectNode previous = rows.putIfAbsent(code, row);
				if (previous != null && !previous.equals(row)) {
					conflicts.add(code);
				}
			}
			active.forEach((code, security) -> {
				capture.expect();
				ObjectNode row = rows.get(code);
				if (conflicts.contains(code)) {
					capture.gaps.put(code, "CONFLICTING_SOURCE_ROWS");
				}
				else if (row == null && suspended.contains(code)) {
					capture.suspended++;
				}
				else if (row == null) {
					capture.gaps.put(code, "EXPECTED_SECURITY_MISSING");
				}
				else if (!date.equals(date(row, "trade_date")) || !validDaily(dataset, row)) {
					capture.gaps.put(code, "INVALID_DAILY_RECORD");
				}
				else {
					capture.add(code, row, normalizeDaily(dataset, row), date.atTime(15, 0));
				}
			});
			if (active.isEmpty()) {
				capture.gaps.put(dataset.name(), "NO_SECURITY_UNIVERSE");
			}
			return capture;
		}

		private Capture indices(LocalDate date) {
			Capture capture = new Capture(TUSHARE);
			if (properties.getBenchmarks().isEmpty()) {
				return failure(TUSHARE, "NO_BENCHMARK_CONFIGURED");
			}
			for (String code : properties.getBenchmarks()) {
				capture.expect();
				List<ObjectNode> rows = fetch("index_daily", Map.of("ts_code", code, "trade_date", date.format(BASIC_DATE)),
						"ts_code,trade_date,open,high,low,close,pre_close,vol,amount");
				if (rows.size() != 1 || !validDaily(IngestDataset.DAILY, rows.get(0))
						|| !date.equals(date(rows.get(0), "trade_date")) || !code.equals(value(rows.get(0), "ts_code"))) {
					capture.gaps.put(code, "BENCHMARK_MISSING_OR_INVALID");
					continue;
				}
				ObjectNode row = rows.get(0);
				capture.add(code, row, normalizeDaily(IngestDataset.DAILY, row).put("asset_type", "INDEX"),
						date.atTime(15, 0));
			}
			return capture;
		}

		private Capture news(LocalDate date) {
			Capture capture = new Capture(TUSHARE);
			for (ObjectNode row : fetch("anns_d", Map.of("ann_date", date.format(BASIC_DATE)),
					"ann_date,rec_time,ts_code,name,title,url")) {
				String url = value(row, "url");
				String title = value(row, "title");
				String code = value(row, "ts_code");
				String key = FactorHash.sha256(date + "|" + code + "|" + title + "|" + url);
				capture.expect();
				if (url.isBlank() || title.isBlank()) {
					capture.gaps.put(key, "INVALID_ANNOUNCEMENT");
					continue;
				}
				capture.add(key, row, row.deepCopy().put("content_hash", key), announcementTime(row));
			}
			return capture;
		}

		private Capture corporateActions(LocalDate exDate) {
			Capture capture = new Capture(TUSHARE);
			for (ObjectNode row : fetch("dividend", Map.of("ex_date", exDate.format(BASIC_DATE), "div_proc", "实施"),
					"ts_code,record_date,ex_date,pay_date,div_listdate,imp_ann_date,stk_div,cash_div,div_proc")) {
				String code = value(row, "ts_code");
				if (!"实施".equals(value(row, "div_proc"))) continue;
				capture.expect();
				String key = code + ":" + value(row, "record_date");
				LocalDate announced = date(row, "imp_ann_date");
				LocalDate record = date(row, "record_date");
				BigDecimal cash = number(row, "cash_div");
				BigDecimal shares = number(row, "stk_div");
				if (code.isBlank() || !exDate.equals(date(row, "ex_date")) || announced == null || record == null
						|| announced.isAfter(record) || !record.isBefore(exDate)
						|| cash == null && shares == null || cash != null && cash.signum() < 0 || shares != null && shares.signum() < 0) {
					capture.gaps.put(key, "INVALID_CORPORATE_ACTION");
					continue;
				}
				if (cash != null && cash.signum() > 0 && beforeExDate(row, "pay_date", exDate)
						|| shares != null && shares.signum() > 0 && beforeExDate(row, "div_listdate", exDate)) {
					capture.gaps.put(key, "CORPORATE_ACTION_SETTLEMENT_MISSING");
					continue;
				}
				capture.add(key, row, row.deepCopy().put("cash_per_share", cash == null ? BigDecimal.ZERO : cash)
						.put("bonus_per_share", shares == null ? BigDecimal.ZERO : shares), announced.atTime(23, 59));
			}
			return capture;
		}

		private boolean beforeExDate(ObjectNode row, String field, LocalDate exDate) {
			LocalDate settlement = date(row, field);
			return settlement == null || settlement.isBefore(exDate);
		}

		private List<ObjectNode> forDate(String api, LocalDate date, String fields) {
			return fetch(api, Map.of("trade_date", date.format(BASIC_DATE)), fields);
		}

		private List<ObjectNode> fetch(String api, Map<String, String> params, String fields) {
			return client.fetch(api, params, fields, heartbeat);
		}
	}

	private static boolean effectiveName(ObjectNode row, LocalDate day) {
		LocalDate start = date(row, "start_date");
		LocalDate end = date(row, "end_date");
		LocalDate announced = date(row, "ann_date");
		return start != null && !day.isBefore(start) && (end == null || !day.isAfter(end))
				&& (announced == null || !day.isBefore(announced));
	}

	static boolean validDaily(IngestDataset dataset, ObjectNode row) {
		return switch (dataset) {
			case DAILY -> positive(row, "open", "high", "low", "close", "pre_close")
					&& nonNegative(row, "vol", "amount")
					&& number(row, "high").compareTo(number(row, "open").max(number(row, "close"))) >= 0
					&& number(row, "low").compareTo(number(row, "open").min(number(row, "close"))) <= 0;
			case DAILY_BASIC -> nonNegative(row, "turnover_rate", "circ_mv");
			case ADJ_FACTOR -> positive(row, "adj_factor");
			case STK_LIMIT -> noPriceLimit(row) || positive(row, "up_limit", "down_limit")
					&& number(row, "up_limit").compareTo(number(row, "down_limit")) >= 0;
			default -> false;
		};
	}

	static ObjectNode normalizeDaily(IngestDataset dataset, ObjectNode row) {
		ObjectNode normalized = row.deepCopy();
		if (dataset == IngestDataset.DAILY) {
			normalized.put("volume_shares", number(row, "vol").movePointRight(2));
			normalized.put("amount_yuan", number(row, "amount").movePointRight(3));
			normalized.put("asset_type", "STOCK");
		}
		else if (dataset == IngestDataset.DAILY_BASIC) {
			normalized.put("turnover_ratio", number(row, "turnover_rate").movePointLeft(2));
			normalized.put("float_market_cap_yuan", number(row, "circ_mv").movePointRight(4));
		}
		else if (dataset == IngestDataset.STK_LIMIT) {
			boolean unlimited = noPriceLimit(row);
			normalized.put("price_limit_applies", !unlimited);
			if (unlimited) {
				normalized.putNull("up_limit");
				normalized.putNull("down_limit");
			}
		}
		return normalized;
	}

	private static boolean noPriceLimit(ObjectNode row) {
		BigDecimal upper = number(row, "up_limit");
		BigDecimal lower = number(row, "down_limit");
		return upper != null && upper.compareTo(NO_LIMIT_UPPER) == 0 && lower != null && lower.signum() == 0;
	}

	private static boolean positive(ObjectNode row, String... names) {
		for (String name : names) {
			if (number(row, name) == null || number(row, name).signum() <= 0) {
				return false;
			}
		}
		return true;
	}

	private static boolean nonNegative(ObjectNode row, String... names) {
		for (String name : names) {
			if (number(row, name) == null || number(row, name).signum() < 0) {
				return false;
			}
		}
		return true;
	}

	private static BigDecimal number(ObjectNode row, String name) {
		JsonNode value = row.path(name);
		return value.isNumber() ? value.decimalValue() : null;
	}

	static String value(ObjectNode row, String field) {
		return row.path(field).asText("");
	}

	static LocalDate date(ObjectNode row, String field) {
		try {
			return LocalDate.parse(value(row, field), BASIC_DATE);
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	private static LocalDateTime announcementTime(ObjectNode row) {
		try {
			return LocalDateTime.parse(value(row, "rec_time").replace(' ', 'T'));
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	private static String source(IngestDataset dataset) {
		return dataset == IngestDataset.SECTOR_MEMBER ? SW2021 : TUSHARE;
	}

	class Capture {

		final String source;
		final Map<String, CapturedRow> rows = new LinkedHashMap<>();
		final Map<String, String> gaps = new LinkedHashMap<>();
		int expected;
		int suspended;
		boolean reconstructed;
		String error;

		Capture(String source) {
			this.source = source;
		}

		void expect() {
			expected++;
		}

		boolean complete() {
			return gaps.isEmpty();
		}

		void add(String key, ObjectNode raw, ObjectNode payload, LocalDateTime eventAt) {
			CapturedRow row = new CapturedRow(raw, payload, eventAt, LocalDateTime.ofInstant(clock.instant(), SHANGHAI));
			CapturedRow previous = rows.putIfAbsent(key, row);
			if (previous != null && !previous.getRaw().equals(raw)) {
				gaps.put(key, "CONFLICTING_SOURCE_ROWS");
			}
		}
	}

	Capture failure(String source, String reason) {
		Capture capture = new Capture(source);
		capture.error = reason;
		capture.gaps.put("DATASET", reason);
		return capture;
	}

	@Value
	static class CapturedRow {

		ObjectNode raw;
		ObjectNode payload;
		LocalDateTime eventAt;
		LocalDateTime firstSeenAt;

	}

}
