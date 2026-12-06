package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.factor.api.dto.ReplayMinuteBackfillDTO;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.vo.ReplayMinuteBackfillVO;
import com.mx.nqboard.factor.service.ReplayMinuteArchiveService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ReplayMinuteArchiveServiceImpl implements ReplayMinuteArchiveService {

	private final TushareClient source;
	private final FactorIntradayStore store;
	private final FactorResearchStore clock;
	private final ObjectMapper mapper;

	@Override
	public ReplayMinuteBackfillVO archive(ReplayMinuteBackfillDTO request) {
		LocalDate day = request.getTradeDate();
		if (!day.isBefore(clock.now().toLocalDate())) throw new CheckedException("补采日期须早于今天");
		String symbol = request.getStockCode();
		String api = "INDEX".equals(request.getAsset()) ? "idx_mins" : "stk_mins";
		var minutes = new ArrayList<IntradayMinuteEntity>();
		try {
			var rows = source.fetch(api, Map.of("ts_code", symbol, "freq", "1min", "start_date", day + " 09:30:00",
					"end_date", day + " 15:00:00"), "ts_code,trade_time,open,high,low,close,vol,amount", () -> { });
			LocalDateTime observed = clock.now();
			Map<LocalDateTime, IntradayMinuteEntity> unique = new HashMap<>();
			Set<LocalDateTime> conflicts = new HashSet<>();
			for (var row : rows) {
				var minute = TushareIntradaySource.minute(day, observed, Set.of(symbol), api, row);
				if (minute == null) continue;
				var previous = unique.putIfAbsent(minute.getMinuteEnd(), minute);
				if (previous != null && !Objects.equals(previous.getContentHash(), minute.getContentHash())) {
					conflicts.add(minute.getMinuteEnd());
				}
			}
			unique.keySet().removeAll(conflicts);
			minutes.addAll(unique.values().stream().sorted(java.util.Comparator.comparing(IntradayMinuteEntity::getMinuteEnd)).toList());
			if (minutes.isEmpty()) return new ReplayMinuteBackfillVO(api, 0, "NO_VALID_BARS");
			String lease = store.claim(day);
			if (lease == null) return new ReplayMinuteBackfillVO(api, 0, "BUSY");
			try {
				store.saveMinutes(day, lease, minutes);
				var state = store.day(day);
				if ("STARTING".equals(state.getStatus()) || "HISTORICAL_ARCHIVE".equals(state.getStatus())) {
					var health = mapper.createObjectNode().put("lastHistoricalSource", api)
							.put("lastHistoricalSymbol", symbol).put("lastHistoricalBars", minutes.size());
					store.status(day, lease, "HISTORICAL_ARCHIVE", health);
				}
			}
			finally {
				store.release(day, lease);
			}
			return new ReplayMinuteBackfillVO(api, minutes.size(), conflicts.isEmpty() ? "READY" : "PARTIAL");
		}
		catch (TushareClient.SourceFailure ex) {
			return new ReplayMinuteBackfillVO(api, 0, ex.getMessage());
		}
	}

}
