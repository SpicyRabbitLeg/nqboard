package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.dto.ResearchDailyDTO;
import com.mx.nqboard.factor.api.dto.ResearchMinutesDTO;
import com.mx.nqboard.factor.api.dto.ResearchNoticesDTO;
import com.mx.nqboard.factor.api.dto.ResearchSelectionDTO;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.IntradayNoticeEntity;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import com.mx.nqboard.factor.mapper.IntradayMinuteMapper;
import com.mx.nqboard.factor.mapper.IntradayNoticeMapper;
import com.mx.nqboard.factor.mapper.RankItemMapper;
import com.mx.nqboard.factor.mapper.SelectionRunMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FactorResearchToolServiceTest {

	private static final String STOCK = "600000.SH";
	private static final LocalDate DAY = LocalDate.of(2026, 12, 4);
	private final ObjectMapper json = new ObjectMapper();
	private final TushareClient tushare = mock(TushareClient.class);
	private final FactorResearchStore clock = mock(FactorResearchStore.class);
	private final FactorDailyDataStore daily = mock(FactorDailyDataStore.class);
	private final FactorIntradayStore intraday = mock(FactorIntradayStore.class);
	private final SelectionRunMapper selections = mock(SelectionRunMapper.class);
	private final RankItemMapper ranks = mock(RankItemMapper.class);
	private final IntradayMinuteMapper minutes = mock(IntradayMinuteMapper.class);
	private final IntradayNoticeMapper notices = mock(IntradayNoticeMapper.class);
	private final FactorResearchToolServiceImpl service = new FactorResearchToolServiceImpl(tushare, clock, daily,
			intraday, selections, ranks, minutes, notices, json);

	@BeforeEach
	void shanghaiTime() {
		when(clock.now()).thenReturn(DAY.atTime(10, 30, 4));
	}

	@Test
	void normalizesDailyUnitsAndUsesOnlyClosedDates() {
		when(tushare.fetch(eq("daily"), anyMap(), anyString(), any())).thenReturn(List.of(
				bar(STOCK).put("trade_date", "20261203"), bar(STOCK).put("trade_date", "20261204"),
				bar("600002.SH").put("trade_date", "20261203")));
		ResearchDailyDTO request = new ResearchDailyDTO();
		request.setSymbol(STOCK);
		var output = service.daily(request);
		assertThat(output.getStatus()).isEqualTo("PARTIAL");
		assertThat(output.getItems()).hasSize(1);
		var first = output.getItems().get(0);
		assertThat(first.path("tradeDate").asText()).isEqualTo("2026-12-03");
		assertThat(first.path("volumeShares").decimalValue()).isEqualByComparingTo("10000");
		assertThat(first.path("amountYuan").decimalValue()).isEqualByComparingTo("1090000");
		assertThat(first.path("occurredAt").asText()).endsWith("+08:00");
	}

	@Test
	void rejectsOversizedDateRequestsBeforeCallingVendor() {
		ResearchDailyDTO request = new ResearchDailyDTO();
		request.setSymbol(STOCK);
		request.setStartDate(DAY.minusDays(31));
		request.setEndDate(DAY);
		assertThat(service.daily(request).getStatus()).isEqualTo("INVALID_RANGE");
		verifyNoInteractions(tushare, daily);
	}

	@Test
	void obtainsHistoricalBarsInOrderAndOmitsLunchAndAuction() {
		when(tushare.fetch(eq("stk_mins"), anyMap(), anyString(), any())).thenReturn(List.of(
				bar(STOCK).put("trade_time", DAY.minusDays(1) + " 15:00:00"),
				bar(STOCK).put("trade_time", DAY.minusDays(1) + " 12:00:00"),
				bar(STOCK).put("trade_time", DAY.minusDays(1) + " 09:30:00"),
				bar(STOCK).put("trade_time", DAY.minusDays(1) + " 09:32:00"),
				bar(STOCK).put("trade_time", DAY.minusDays(1) + " 09:31:00")));
		ResearchMinutesDTO request = new ResearchMinutesDTO();
		request.setSymbol(STOCK);
		request.setTradeDate(DAY.minusDays(1));
		request.setLimit(2);
		var result = service.minutes(request);
		assertThat(result.getStatus()).isEqualTo("OK");
		assertThat(result.isTruncated()).isTrue();
		assertThat(result.getItems()).extracting(row -> row.path("occurredAt").asText())
				.containsExactly("2026-12-03T09:32+08:00", "2026-12-03T15:00+08:00");
		assertThat(result.getItems().get(0).path("amountYuan").decimalValue()).isEqualByComparingTo("1090");
	}

	@Test
	void usesOnlyTaggedLocalIndexArchiveIfIndexPermissionIsMissing() {
		when(tushare.fetch(eq("rt_idx_min_daily"), anyMap(), anyString(), any()))
				.thenThrow(new TushareClient.SourceFailure("PERMISSION_DENIED"));
		ResearchMinutesDTO request = new ResearchMinutesDTO();
		request.setAsset("INDEX");
		request.setSymbol("000001.SH");
		var denied = service.minutes(request);
		assertThat(denied.getStatus()).isEqualTo("SOURCE_ERROR");
		assertThat(denied.getReason()).isEqualTo("PERMISSION_DENIED");

		IntradayMinuteEntity line = new IntradayMinuteEntity();
		line.setId(3L);
		line.setStockCode("000001.SH");
		line.setSource("rt_idx_min");
		line.setMinuteEnd(DAY.atTime(9, 45));
		line.setAvailableAt(DAY.atTime(9, 45, 13));
		line.setClosePrice(BigDecimal.valueOf(3000));
		when(minutes.selectList(any())).thenReturn(List.of(line));
		var fallback = service.minutes(request);
		assertThat(fallback.getStatus()).isEqualTo("PARTIAL");
		assertThat(fallback.getSource()).isEqualTo("FACTOR_MINUTE_ARCHIVE");
		assertThat(fallback.getReason()).isEqualTo("PERMISSION_DENIED");
		assertThat(fallback.getItems().get(0).path("id").asText()).isEqualTo("minute:3");
	}

	@Test
	void selectionAndNoticesUseOnlyLocalRecordsWithReferences() {
		SelectionRunEntity run = new SelectionRunEntity();
		run.setId(7L);
		run.setSnapshotId(8L);
		run.setTradeDate(DAY.minusDays(1));
		run.setTargetDate(DAY);
		run.setUpdateTime(DAY.minusDays(1).atTime(21, 30));
		run.setSelectedCount(1);
		when(selections.selectOne(any())).thenReturn(run);
		RankItemEntity rank = new RankItemEntity();
		rank.setId(9L);
		rank.setObjectCode(STOCK);
		rank.setRankNo(1);
		rank.setKind("STOCK");
		rank.setDetail("{}");
		when(ranks.selectList(any())).thenReturn(List.of(rank));
		when(intraday.json("{}")).thenReturn(json.createObjectNode());
		assertThat(service.selection(new ResearchSelectionDTO()).getItems())
				.extracting(item -> item.path("id").asText()).containsExactly("selection:7", "rank:9");

		IntradayNoticeEntity notice = new IntradayNoticeEntity();
		notice.setId(10L);
		notice.setStockCode(STOCK);
		notice.setAnnDate(DAY);
		notice.setAvailableAt(DAY.atTime(9, 0));
		notice.setUrl("https://example.com/announcement");
		when(notices.selectList(any())).thenReturn(List.of(notice));
		ResearchNoticesDTO request = new ResearchNoticesDTO();
		request.setSymbol(STOCK);
		var archived = service.notices(request);
		assertThat(archived.getItems().get(0).path("url").asText()).isEqualTo("https://example.com/announcement");
		assertThat(archived.getItems().get(0).path("availableAt").asText()).endsWith("+08:00");
		verifyNoInteractions(tushare);
	}

	private ObjectNode bar(String symbol) {
		return json.createObjectNode().put("ts_code", symbol).put("open", 10).put("high", 11).put("low", 9)
				.put("close", 10.9).put("pre_close", 10).put("vol", 100).put("amount", 1090);
	}

}
