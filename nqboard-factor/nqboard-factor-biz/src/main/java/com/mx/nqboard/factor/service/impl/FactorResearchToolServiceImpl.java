package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.dto.ResearchDailyDTO;
import com.mx.nqboard.factor.api.dto.ResearchMinutesDTO;
import com.mx.nqboard.factor.api.dto.ResearchNoticesDTO;
import com.mx.nqboard.factor.api.dto.ResearchSelectionDTO;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.IntradayNoticeEntity;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.vo.ResearchQueryVO;
import com.mx.nqboard.factor.mapper.IntradayMinuteMapper;
import com.mx.nqboard.factor.mapper.IntradayNoticeMapper;
import com.mx.nqboard.factor.mapper.RankItemMapper;
import com.mx.nqboard.factor.mapper.SelectionRunMapper;
import com.mx.nqboard.factor.service.FactorResearchToolService;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;

@Service
@RequiredArgsConstructor
public class FactorResearchToolServiceImpl implements FactorResearchToolService {

	private static final DateTimeFormatter BASIC = DateTimeFormatter.BASIC_ISO_DATE;
	private static final DateTimeFormatter PROVIDER_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
	private static final LocalTime FIRST = LocalTime.of(9, 31);
	private static final LocalTime MORNING_END = LocalTime.of(11, 30);
	private static final LocalTime AFTERNOON = LocalTime.of(13, 1);
	private static final LocalTime CLOSE = LocalTime.of(15, 0);
	private static final int MAX_NOTICES = 30;
	private static final int MAX_SELECTION = 15;

	private final TushareClient tushare;
	private final FactorResearchStore clock;
	private final FactorDailyDataStore data;
	private final FactorIntradayStore intraday;
	private final SelectionRunMapper selections;
	private final RankItemMapper ranks;
	private final IntradayMinuteMapper minuteRows;
	private final IntradayNoticeMapper notices;
	private final ObjectMapper json;

	@Override
	public ResearchQueryVO daily(ResearchDailyDTO request) {
		LocalDateTime now = clock.now();
		LocalDate requestedEnd = Objects.requireNonNullElse(request.getEndDate(), now.toLocalDate());
		LocalDate start = Objects.requireNonNullElseGet(request.getStartDate(), () -> requestedEnd.minusDays(6));
		if (!validDates(start, requestedEnd, now.toLocalDate(), 31)) {
			return invalid(now, "DAILY_RANGE_MAX_31_DAYS");
		}
		LocalDate lastClosed = now.toLocalTime().isBefore(CLOSE) ? now.toLocalDate().minusDays(1) : now.toLocalDate();
		LocalDate end = requestedEnd.isAfter(lastClosed) ? lastClosed : requestedEnd;
		String api = "INDEX".equals(request.getAsset()) ? "index_daily" : "daily";
		if (end.isBefore(start)) {
			return result("NO_DATA", api, now, List.of(), false, "DAILY_NOT_CLOSED");
		}
		Feed feed = fetch(api, Map.of("ts_code", request.getSymbol(), "start_date", start.format(BASIC),
				"end_date", end.format(BASIC)), "ts_code,trade_date,open,high,low,close,pre_close,vol,amount");
		LocalDateTime received = clock.now();
		NavigableMap<LocalDate, JsonNode> rows = new TreeMap<>();
		for (JsonNode item : feed.getRows()) {
			LocalDate date = day(item.path("trade_date").asText());
			if (!request.getSymbol().equals(item.path("ts_code").asText()) || date == null
					|| date.isBefore(start) || date.isAfter(end) || !validBar(item)) {
				continue;
			}
			ObjectNode bar = bar(request.getSymbol(), api, date.atTime(CLOSE), received, item,
					number(item, "vol").movePointRight(2), number(item, "amount").movePointRight(3));
			bar.put("tradeDate", date.toString());
			bar.set("previousClose", item.path("pre_close"));
			rows.putIfAbsent(date, bar);
		}
		if (!rows.isEmpty()) {
			String reason = rows.size() != feed.getRows().size() ? "INVALID_SOURCE_ROWS"
					: end.isBefore(requestedEnd) ? "DAILY_NOT_CLOSED" : null;
			return result(reason == null ? "OK" : "PARTIAL", api, received, List.copyOf(rows.values()), false, reason);
		}

		IngestDataset dataset = "INDEX".equals(request.getAsset()) ? IngestDataset.INDEX_DAILY : IngestDataset.DAILY;
		List<JsonNode> stored = new ArrayList<>();
		for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
			IngestSliceEntity slice = dataset == IngestDataset.DAILY ? data.dailyInput(date, now) : data.input(date, dataset, now);
			var row = data.symbolRow(slice, request.getSymbol());
			if (row != null) {
				JsonNode payload = row.getPayload();
				ObjectNode bar = bar(request.getSymbol(), "FACTOR_DAILY_ARCHIVE", date.atTime(CLOSE), slice.getAvailableAt(),
						payload, number(payload, "volume_shares"), number(payload, "amount_yuan"));
				bar.put("tradeDate", date.toString()).put("id", "source:" + row.getId());
				bar.set("previousClose", payload.path("pre_close"));
				stored.add(bar);
			}
		}
		String reason = feed.getError() == null ? "NO_VALID_PROVIDER_ROWS" : feed.getError();
		return stored.isEmpty() ? unavailable(api, received, feed) : result("PARTIAL", "FACTOR_DAILY_ARCHIVE", received, stored, false, reason);
	}

	@Override
	public ResearchQueryVO minutes(ResearchMinutesDTO request) {
		LocalDateTime now = clock.now();
		LocalDate date = Objects.requireNonNullElse(request.getTradeDate(), now.toLocalDate());
		LocalTime from = request.getFrom();
		LocalTime to = request.getTo();
		int limit = request.getLimit();
		if (date.isAfter(now.toLocalDate()) || from.isBefore(FIRST) || to.isAfter(CLOSE) || from.isAfter(to)) {
			return invalid(now, "MINUTES_USE_ONE_DAY_0931_TO_1500");
		}
		LocalDateTime start = date.atTime(from);
		LocalDateTime stop = date.atTime(to);
		if (start.isAfter(now)) {
			return result("NO_DATA", "MINUTES", now, List.of(), false, "MINUTES_NOT_CLOSED");
		}
		LocalDateTime end = stop.isAfter(now) ? now : stop;
		boolean index = "INDEX".equals(request.getAsset());
		boolean today = date.equals(now.toLocalDate());
		String api = today ? index ? "rt_idx_min_daily" : "rt_min_daily" : index ? "idx_mins" : "stk_mins";
		Map<String, String> params = today ? Map.of("ts_code", request.getSymbol(), "freq", "1MIN")
				: Map.of("ts_code", request.getSymbol(), "freq", "1min", "start_date", start.format(PROVIDER_TIME),
						"end_date", end.format(PROVIDER_TIME));
		String timeField = today ? "time" : "trade_time";
		Feed feed = fetch(api, params, "ts_code," + timeField + ",open,high,low,close,vol,amount");
		LocalDateTime received = clock.now();
		NavigableMap<LocalDateTime, JsonNode> rows = new TreeMap<>();
		for (JsonNode item : feed.getRows()) {
			String code = item.path("ts_code").asText(item.path("code").asText());
			LocalDateTime minute = time(item.path(timeField).asText());
			if (!request.getSymbol().equals(code) || minute == null || minute.isBefore(start) || minute.isAfter(end)
					|| !insideSession(minute.toLocalTime()) || !validBar(item)) {
				continue;
			}
			rows.putIfAbsent(minute, bar(code, api, minute, received, item, number(item, "vol"), number(item, "amount")));
		}
		if (!rows.isEmpty()) {
			return last("OK", api, received, rows, limit, null);
		}

		List<IntradayMinuteEntity> local = minuteRows.selectList(lambdaQuery(IntradayMinuteEntity.class)
				.eq(IntradayMinuteEntity::getStockCode, request.getSymbol())
				.in(IntradayMinuteEntity::getSource, index ? List.of("rt_idx_min", "rt_idx_min_daily", "idx_mins")
						: List.of("rt_min", "rt_min_daily", "stk_mins"))
				.between(IntradayMinuteEntity::getMinuteEnd, start, end).le(IntradayMinuteEntity::getAvailableAt, now)
				.orderByAsc(IntradayMinuteEntity::getMinuteEnd, IntradayMinuteEntity::getAvailableAt, IntradayMinuteEntity::getId));
		for (IntradayMinuteEntity item : local) {
			ObjectNode bar = json.createObjectNode().put("id", "minute:" + item.getId()).put("symbol", item.getStockCode())
					.put("source", item.getSource()).put("occurredAt", timestamp(item.getMinuteEnd()))
					.put("availableAt", timestamp(item.getAvailableAt())).put("open", item.getOpenPrice()).put("high", item.getHighPrice())
					.put("low", item.getLowPrice()).put("close", item.getClosePrice()).put("volumeShares", item.getVolume())
					.put("amountYuan", item.getAmount());
			rows.putIfAbsent(item.getMinuteEnd(), bar);
		}
		String reason = feed.getError() == null ? "NO_VALID_PROVIDER_ROWS" : feed.getError();
		return rows.isEmpty() ? unavailable(api, received, feed)
				: last("PARTIAL", "FACTOR_MINUTE_ARCHIVE", received, rows, limit, reason);
	}

	@Override
	public ResearchQueryVO selection(ResearchSelectionDTO request) {
		LocalDateTime now = clock.now();
		String source = "FACTOR_SELECTION";
		LocalDate date = request.getDecisionDate();
		if (date != null && date.isAfter(now.toLocalDate())) {
			return invalid(now, "FUTURE_DECISION_DATE");
		}
		var run = selections.selectOne(lambdaQuery(SelectionRunEntity.class)
				.le(SelectionRunEntity::getTradeDate, now.toLocalDate()).eq(date != null, SelectionRunEntity::getTradeDate, date)
				.eq(SelectionRunEntity::getStatus, "READY").orderByDesc(SelectionRunEntity::getTradeDate, SelectionRunEntity::getId)
				.last("LIMIT 1"));
		if (run == null) {
			return result("NO_DATA", source, now, List.of(), false, "SELECTION_NOT_PUBLISHED");
		}
		var selected = ranks.selectList(lambdaQuery(RankItemEntity.class).eq(RankItemEntity::getRunId, run.getId())
				.eq(RankItemEntity::getKind, "STOCK")
				.eq(request.getSymbol() != null, RankItemEntity::getObjectCode, request.getSymbol())
				.eq(request.getSector() != null, RankItemEntity::getSectorCode, request.getSector())
				.eq(request.getSymbol() == null, RankItemEntity::getSelectionStatus, "SELECTED")
				.orderByAsc(RankItemEntity::getRankNo).last("LIMIT 16"));
		List<JsonNode> rows = new ArrayList<>();
		rows.add(json.createObjectNode().put("type", "selectionRun").put("id", "selection:" + run.getId())
				.put("decisionDate", run.getTradeDate().toString()).put("targetDate", run.getTargetDate().toString())
				.put("snapshotId", run.getSnapshotId().toString()).put("availableAt", timestamp(run.getUpdateTime()))
				.put("gate", run.getGateStatus()).put("selectedCount", run.getSelectedCount()).put("reason", run.getReason()));
		if (request.getSector() != null) {
			var sector = ranks.selectOne(lambdaQuery(RankItemEntity.class).eq(RankItemEntity::getRunId, run.getId())
					.eq(RankItemEntity::getKind, "SECTOR").eq(RankItemEntity::getObjectCode, request.getSector()));
			if (sector != null) {
				rows.add(rank(sector));
			}
		}
		selected.stream().limit(MAX_SELECTION).map(this::rank).forEach(rows::add);
		return result("OK", source, now, rows, selected.size() > MAX_SELECTION,
				rows.size() == 1 ? "NO_MATCHING_RANKS" : null);
	}

	@Override
	public ResearchQueryVO notices(ResearchNoticesDTO request) {
		LocalDateTime now = clock.now();
		String source = "FACTOR_NOTICE_ARCHIVE";
		LocalDate end = Objects.requireNonNullElse(request.getEndDate(), now.toLocalDate());
		LocalDate start = Objects.requireNonNullElseGet(request.getStartDate(), () -> end.minusDays(6));
		if (!validDates(start, end, now.toLocalDate(), 31)) {
			return invalid(now, "NOTICE_RANGE_MAX_31_DAYS");
		}
		var matches = notices.selectList(lambdaQuery(IntradayNoticeEntity.class).eq(IntradayNoticeEntity::getStockCode, request.getSymbol())
				.between(IntradayNoticeEntity::getAnnDate, start, end)
				.le(IntradayNoticeEntity::getAvailableAt, now)
				.and(q -> q.isNull(IntradayNoticeEntity::getEventAt).or().le(IntradayNoticeEntity::getEventAt, now))
				.orderByDesc(IntradayNoticeEntity::getAnnDate, IntradayNoticeEntity::getAvailableAt, IntradayNoticeEntity::getId)
				.last("LIMIT 31"));
		List<JsonNode> rows = matches.stream().limit(MAX_NOTICES).<JsonNode>map(item -> json.createObjectNode()
				.put("id", "notice:" + item.getId()).put("symbol", item.getStockCode()).put("source", "anns_d")
				.put("title", item.getTitle()).put("url", item.getUrl()).put("publishedDate", item.getAnnDate().toString())
				.put("occurredAt", timestamp(item.getEventAt())).put("availableAt", timestamp(item.getAvailableAt()))).toList();
		return result(rows.isEmpty() ? "NO_DATA" : "OK", source, now, rows, matches.size() > MAX_NOTICES,
				rows.isEmpty() ? "NO_ARCHIVED_NOTICES" : null);
	}

	private ObjectNode rank(RankItemEntity row) {
		return json.createObjectNode().put("id", "rank:" + row.getId()).put("type", row.getKind())
				.put("code", row.getObjectCode()).put("sector", row.getSectorCode())
				.put("rank", row.getRankNo()).put("status", row.getSelectionStatus()).put("score", row.getScore())
				.set("factors", intraday.json(row.getDetail()));
	}

	private Feed fetch(String api, Map<String, String> params, String fields) {
		try {
			return new Feed(tushare.fetch(api, params, fields, () -> { }), null);
		}
		catch (TushareClient.SourceFailure ex) {
			return new Feed(List.of(), ex.getMessage());
		}
	}

	private ObjectNode bar(String symbol, String source, LocalDateTime at, LocalDateTime seen,
			JsonNode raw, BigDecimal shares, BigDecimal yuan) {
		ObjectNode row = json.createObjectNode().put("id", source + ":" + symbol + ":" + at).put("symbol", symbol)
				.put("source", source).put("occurredAt", timestamp(at)).put("availableAt", timestamp(seen))
				.put("volumeShares", shares).put("amountYuan", yuan);
		for (String field : List.of("open", "high", "low", "close")) {
			row.set(field, raw.path(field));
		}
		return row;
	}

	private static boolean validBar(JsonNode row) {
		for (String field : List.of("open", "high", "low", "close", "vol", "amount")) {
			BigDecimal value = number(row, field);
			if (value == null || value.signum() < 0) {
				return false;
			}
		}
		BigDecimal high = number(row, "high");
		BigDecimal low = number(row, "low");
		return low.signum() > 0 && high.compareTo(number(row, "open").max(number(row, "close"))) >= 0
				&& low.compareTo(number(row, "open").min(number(row, "close"))) <= 0;
	}

	private static BigDecimal number(JsonNode row, String field) {
		return row.path(field).isNumber() ? row.path(field).decimalValue() : null;
	}

	private static boolean validDates(LocalDate start, LocalDate end, LocalDate today, int days) {
		return !start.isAfter(end) && !end.isAfter(today) && ChronoUnit.DAYS.between(start, end) < days;
	}

	private static boolean insideSession(LocalTime time) {
		return time.getSecond() == 0 && time.getNano() == 0
				&& ((!time.isBefore(FIRST) && !time.isAfter(MORNING_END)) || (!time.isBefore(AFTERNOON) && !time.isAfter(CLOSE)));
	}

	private static LocalDate day(String value) {
		try {
			return LocalDate.parse(value, BASIC);
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	private static LocalDateTime time(String value) {
		try {
			return LocalDateTime.parse(value.replace(' ', 'T'));
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	private static String timestamp(LocalDateTime time) {
		return time == null ? null : time.atZone(SHANGHAI).toOffsetDateTime().toString();
	}

	private static ResearchQueryVO last(String status, String source, LocalDateTime now,
			NavigableMap<LocalDateTime, JsonNode> rows, int limit, String reason) {
		List<JsonNode> recent = new ArrayList<>(rows.descendingMap().values().stream().limit(limit).toList());
		java.util.Collections.reverse(recent);
		return result(status, source, now, recent, rows.size() > limit, reason);
	}

	private static ResearchQueryVO invalid(LocalDateTime now, String reason) {
		return result("INVALID_RANGE", "NQBOARD", now, List.of(), false, reason);
	}

	private static ResearchQueryVO unavailable(String source, LocalDateTime now, Feed feed) {
		return result(feed.getError() == null ? "NO_DATA" : "SOURCE_ERROR", source, now, List.of(), false,
				feed.getError() == null ? "NO_VALID_PROVIDER_ROWS" : feed.getError());
	}

	private static ResearchQueryVO result(String status, String source, LocalDateTime now, List<JsonNode> items,
			boolean truncated, String reason) {
		return new ResearchQueryVO(status, source, timestamp(now), items, truncated, reason);
	}

	@Value
	static class Feed {
		List<ObjectNode> rows;
		String error;
	}

}
