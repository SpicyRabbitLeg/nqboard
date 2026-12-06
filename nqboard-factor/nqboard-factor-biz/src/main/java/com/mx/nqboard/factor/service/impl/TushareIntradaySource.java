package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.IntradayNoticeEntity;
import com.mx.nqboard.factor.utils.FactorHash;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @author SpicyRabbitLeg
 */
@Component
@RequiredArgsConstructor
class TushareIntradaySource {

	static final String BENCHMARK = "000001.SH";
	private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
	private static final String MINUTE_FIELDS = "ts_code,time,open,high,low,close,vol,amount";

	private final TushareClient client;
	private final FactorResearchStore clock;

	Capture<IntradayNoticeEntity> notices(LocalDate day, Runnable renew) {
		Capture<ObjectNode> feed = fetch("anns_d", Map.of("ann_date", day.format(DATE)),
				"ann_date,rec_time,ts_code,title,url", renew);
		LocalDateTime available = clock.now();
		List<IntradayNoticeEntity> results = new ArrayList<>();
		for (JsonNode raw : feed.getRows()) {
			String code = raw.path("ts_code").asText();
			String title = raw.path("title").asText();
			String url = raw.path("url").asText();
			if (!day.format(DATE).equals(raw.path("ann_date").asText()) || code.isBlank() || title.isBlank()
					|| title.length() > 400 || url.length() > 1000) {
				continue;
			}
			IntradayNoticeEntity row = new IntradayNoticeEntity();
			row.setNoticeKey(FactorHash.sha256(day + "|" + code + "|" + title + "|" + url));
			row.setStockCode(code);
			row.setTitle(title);
			row.setUrl(url);
			row.setAnnDate(day);
			row.setEventAt(timestamp(raw.path("rec_time").asText()));
			row.setAvailableAt(available);
			results.add(row);
		}
		return new Capture<>(feed.getStatus(), results);
	}

	Capture<ObjectNode> suspensions(LocalDate date, Runnable renew) {
		return fetch("suspend_d", Map.of("trade_date", date.format(DATE)),
				"ts_code,trade_date,suspend_timing,suspend_type", renew);
	}

	Set<String> suspended(LocalDate date, Capture<ObjectNode> feed) {
		Set<String> suspended = new HashSet<>();
		for (JsonNode row : feed.getRows()) {
			if (!date.format(DATE).equals(row.path("trade_date").asText())) {
				continue;
			}
			String timing = row.path("suspend_timing").asText("");
			if ("S".equals(row.path("suspend_type").asText()) && (timing.isBlank() || "09:30-15:00".equals(timing))) {
				suspended.add(row.path("ts_code").asText());
			}
		}
		return suspended;
	}

	Capture<ObjectNode> auction(LocalDate date, Runnable renew) {
		return fetch("stk_auction", Map.of("trade_date", date.format(DATE)),
				"ts_code,trade_date,vol,price,amount,pre_close,volume_ratio", renew);
	}

	Map<String, ObjectNode> validAuctionRows(LocalDate date, Capture<ObjectNode> feed) {
		Map<String, ObjectNode> byCode = new HashMap<>();
		Set<String> conflicting = new HashSet<>();
		for (ObjectNode row : feed.getRows()) {
			if (!date.format(DATE).equals(row.path("trade_date").asText()) || positive(row, "price") == null) {
				continue;
			}
			String code = row.path("ts_code").asText();
			ObjectNode previous = byCode.putIfAbsent(code, row);
			if (previous != null && !previous.equals(row)) {
				conflicting.add(code);
			}
		}
		conflicting.forEach(byCode::remove);
		return byCode;
	}

	Capture<IntradayMinuteEntity> minutes(LocalDate date, List<String> codes, String api, Runnable renew) {
		if (codes.isEmpty()) {
			return new Capture<>("NOT_REQUIRED", List.of());
		}
		List<IntradayMinuteEntity> results = new ArrayList<>();
		String status = "EMPTY";
		for (int i = 0; i < codes.size(); i += 100) {
			List<String> requested = codes.subList(i, Math.min(i + 100, codes.size()));
			Capture<ObjectNode> feed = fetch(api, Map.of("ts_code", String.join(",", requested), "freq", "1MIN"),
					MINUTE_FIELDS, renew);
			LocalDateTime available = clock.now();
			status = feed.getStatus();
			for (ObjectNode raw : feed.getRows()) {
				IntradayMinuteEntity row = minute(date, available, Set.copyOf(requested), api, raw);
				if (row != null) {
					results.add(row);
				}
			}
			if (!"OK".equals(status)) {
				break;
			}
		}
		return new Capture<>(results.isEmpty() && "OK".equals(status) ? "INVALID_OR_STALE" : status, results);
	}

	static IntradayMinuteEntity minute(LocalDate date, LocalDateTime available, Set<String> codes,
			String api, JsonNode raw) {
		String code = raw.path("ts_code").asText(raw.path("code").asText());
		LocalDateTime end = timestamp(raw.path("time").asText(raw.path("trade_time").asText()));
		BigDecimal open = positive(raw, "open");
		BigDecimal low = positive(raw, "low");
		BigDecimal high = positive(raw, "high");
		BigDecimal close = positive(raw, "close");
		BigDecimal volume = number(raw, "vol");
		BigDecimal amount = number(raw, "amount");
		if (!codes.contains(code) || end == null || !date.equals(end.toLocalDate()) || end.isAfter(available)
				|| !("stk_mins".equals(api) || "idx_mins".equals(api) ? ReplayMarketTape.continuous(end)
						: IntradayVwapRule.closedSessionMinute(end)) || open == null || low == null || high == null || close == null
				|| high.compareTo(open.max(close)) < 0 || low.compareTo(open.min(close)) > 0
				|| volume == null || volume.signum() < 0 || amount == null || amount.signum() < 0
				|| (volume.signum() == 0) != (amount.signum() == 0)) {
			return null;
		}
		IntradayMinuteEntity row = new IntradayMinuteEntity();
		row.setStockCode(code);
		row.setMinuteEnd(end);
		row.setAvailableAt(available);
		row.setSource(api);
		row.setContentHash(FactorHash.sha256(code + "|" + end + "|" + api + "|" + List.of(open, high, low, close, volume, amount)
				.stream().map(value -> value.stripTrailingZeros().toPlainString()).toList()));
		row.setOpenPrice(open);
		row.setHighPrice(high);
		row.setLowPrice(low);
		row.setClosePrice(close);
		row.setVolume(volume);
		row.setAmount(amount);
		return row;
	}

	static BigDecimal positive(JsonNode raw, String field) {
		BigDecimal value = number(raw, field);
		return value != null && value.signum() > 0 ? value : null;
	}

	private static BigDecimal number(JsonNode raw, String field) {
		JsonNode value = raw.path(field);
		return value.isNumber() ? value.decimalValue() : null;
	}

	private static LocalDateTime timestamp(String time) {
		try {
			return LocalDateTime.parse(time.replace(' ', 'T'));
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	private Capture<ObjectNode> fetch(String api, Map<String, String> params, String fields, Runnable renew) {
		try {
			List<ObjectNode> rows = client.fetch(api, params, fields, renew);
			return new Capture<>(rows.isEmpty() ? "EMPTY" : "OK", rows);
		}
		catch (TushareClient.SourceFailure ex) {
			return new Capture<>(ex.getMessage(), List.of());
		}
	}

	@Value
	static class Capture<T> {
		String status;
		List<T> rows;
	}

}
