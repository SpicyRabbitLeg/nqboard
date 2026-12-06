package com.mx.nqboard.factor.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.dto.DailyBacktestDTO;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.entity.SelectionTaskEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.api.entity.SnapshotItemEntity;
import com.mx.nqboard.factor.api.entity.SourceRecordEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.dto.BackfillDTO;
import com.mx.nqboard.factor.config.FactorIngestProperties;
import com.mx.nqboard.factor.mapper.IngestSliceMapper;
import com.mx.nqboard.factor.mapper.SelectionTaskMapper;
import com.mx.nqboard.factor.mapper.SnapshotItemMapper;
import com.mx.nqboard.factor.mapper.SnapshotMapper;
import com.mx.nqboard.factor.mapper.SourceRecordMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.mx.nqboard.factor.api.enums.IngestDataset.ADJ_FACTOR;
import static com.mx.nqboard.factor.api.enums.IngestDataset.CALENDAR;
import static com.mx.nqboard.factor.api.enums.IngestDataset.DAILY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.INDEX_DAILY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.RISK_WARNING;
import static com.mx.nqboard.factor.api.enums.IngestDataset.SECTOR_MEMBER;
import static com.mx.nqboard.factor.api.enums.IngestDataset.SECURITY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.STK_LIMIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;

/**
 * @author SpicyRabbitLeg
 */
@SpringJUnitConfig(FactorPhaseTwoIntegrationTest.Config.class)
@EnabledIfEnvironmentVariable(named = "FACTOR_TEST_JDBC_URL", matches = ".+")
class FactorPhaseTwoIntegrationTest {

	private static final LocalDate FIRST = LocalDate.of(2026, 11, 23);
	private static final LocalDate LAST = LocalDate.of(2026, 12, 2);
	private static final LocalDateTime LOADED = LocalDateTime.of(2026, 12, 4, 20, 0);
	private final ObjectMapper json = new ObjectMapper();

	@Autowired private Clock clock;
	@Autowired private FactorResearchServiceImpl service;
	@Autowired private FactorResearchWorker worker;
	@Autowired private IngestSliceMapper slices;
	@Autowired private SourceRecordMapper rows;
	@Autowired private SnapshotMapper snapshots;
	@Autowired private SnapshotItemMapper snapshotItems;
	@Autowired private SelectionTaskMapper tasks;
	@Autowired private FactorIngestStore ingestStore;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		FactorIngestStoreTest.database(registry);
	}

	@Test
	void consumesSnapshotsAndRunsThreeGroupsForEightDecisionDays() {
		when(clock.instant()).thenReturn(Instant.parse("2026-12-05T05:00:00Z"));
		seed();
		for (int i = 0; i < 12; i++) worker.select();

		var selection = service.selections(new Page<>(1, 10), LocalDate.of(2026, 11, 24))
				.getRecords().get(0);
		assertThat(selection.getStatus()).isEqualTo("READY");
		assertThat(selection.getGateStatus()).isEqualTo("NORMAL");
		assertThat(service.ranking(new Page<>(1, 10), Long.parseLong(selection.getId()), "STOCK", "SELECTED", null)
				.getTotal()).isEqualTo(4);
		assertThat(service.ranking(new Page<>(1, 10), Long.parseLong(selection.getId()), "STOCK", "NEAR_MISS", null)
				.getTotal()).isEqualTo(4);

		DailyBacktestDTO request = new DailyBacktestDTO();
		request.setStartDate(FIRST);
		request.setEndDate(LAST);
		request.setInitialCash(new BigDecimal("1000000"));
		request.setRequestId("phase-two-eight-day-fixture");
		String id = service.submit(request, "fixture").getRunId();
		assertThat(service.submit(request, "fixture").getRunId()).isEqualTo(id);
		worker.backtest();
		var completed = service.backtest(Long.parseLong(id));
		assertThat(completed.getStatus()).isEqualTo("READY");
		assertThat(completed.getReport().path("validDecisionDays").asInt()).isEqualTo(8);
		assertThat(completed.getReport().path("unavailableDecisionDays").asInt()).isZero();
		assertThat(completed.getReport().path("pairedCount").asInt()).isEqualTo(32);
		assertThat(completed.getReport().path("results").size()).isEqualTo(3);
		var page = service.fills(new Page<>(1, 12), Long.parseLong(id), "CANDIDATE", null);
		assertThat(page.getTotal()).isGreaterThan(30);
		assertThat(page.getRecords()).allSatisfy(fill -> {
			assertThat(fill.getSnapshotId()).isNotBlank();
			assertThat(fill.getTradeDate()).isAfter(fill.getSignalDate());
		});
	}

	@Test
	@EnabledIfEnvironmentVariable(named = "FACTOR_VERIFY_LIVE", matches = "true")
	@EnabledIfEnvironmentVariable(named = "TUSHARE_TOKEN", matches = ".+")
	void verifiesTheRealEightDayWindow() {
		Clock real = Clock.systemUTC();
		when(clock.instant()).thenAnswer(invocation -> real.instant());
		when(clock.withZone(SHANGHAI)).thenReturn(real.withZone(SHANGHAI));
		FactorIngestProperties properties = new FactorIngestProperties();
		properties.setTushareToken(System.getenv("TUSHARE_TOKEN"));
		properties.setRequestsPerMinute(155);
		var collector = new FactorSourceCollector(new TushareClient(json, properties), properties, json, clock);
		var ingest = new FactorIngestServiceImpl(ingestStore, properties, clock);
		var ingestWorker = new FactorIngestWorker(ingestStore, collector, json, clock);
		collectLive(ingest, ingestWorker, CALENDAR, LocalDate.of(2026, 8, 25), LocalDate.of(2026, 8, 25));
		collectLive(ingest, ingestWorker, CALENDAR, LocalDate.of(2026, 9, 25), LocalDate.of(2026, 9, 25));
		collectLive(ingest, ingestWorker, DAILY, LocalDate.of(2026, 10, 26), LocalDate.of(2026, 11, 19));
		collectLive(ingest, ingestWorker, IngestDataset.CLOSE, LocalDate.of(2026, 11, 20), LocalDate.of(2026, 12, 4));

		for (int i = 0; i < 12; i++) worker.select();
		runRealBacktest();
	}

	@Test
	@EnabledIfEnvironmentVariable(named = "FACTOR_VERIFY_STORED", matches = "true")
	void rerunsTheStoredRealEightDayWindow() {
		Clock real = Clock.systemUTC();
		when(clock.instant()).thenAnswer(invocation -> real.instant());
		when(clock.withZone(SHANGHAI)).thenReturn(real.withZone(SHANGHAI));
		String token = System.getenv("TUSHARE_TOKEN");
		if (token != null && !token.isBlank()) {
			var properties = new FactorIngestProperties();
			properties.setTushareToken(token);
			var collector = new FactorSourceCollector(new TushareClient(json, properties), properties, json, clock);
			var ingestWorker = new FactorIngestWorker(ingestStore, collector, json, clock);
			ingestStore.wakeClose(FIRST, LAST.plusDays(2));
			ingestWorker.poll();
		}
		for (int i = 0; i < 12; i++) worker.select();
		runRealBacktest();
	}

	private void runRealBacktest() {
		DailyBacktestDTO dto = new DailyBacktestDTO();
		dto.setStartDate(FIRST);
		dto.setEndDate(LAST);
		dto.setInitialCash(new BigDecimal("10000000"));
		dto.setRequestId(UUID.randomUUID().toString());
		String runId = service.submit(dto, "live-phase-two").getRunId();
		worker.backtest();
		var run = service.backtest(Long.parseLong(runId));
		assertThat(run.getStatus()).isEqualTo("READY");
		var report = run.getReport();
		org.slf4j.LoggerFactory.getLogger(getClass()).info(
				"Real daily validation {}: {} valid days, {} candidates, {} matches, unavailable {}",
				runId, report.path("validDecisionDays"), report.path("candidateCount"), report.path("pairedCount"),
				report.path("unavailable"));
		assertThat(report.path("validDecisionDays").asInt()).isEqualTo(8);
	}

	private void collectLive(FactorIngestServiceImpl service, FactorIngestWorker worker,
							 IngestDataset dataset, LocalDate start, LocalDate end) {
		String id = service.backfill("live-phase-two", new BackfillDTO(dataset, start, end,
				"日频回测真实源验证", UUID.randomUUID().toString())).getRunId();
		worker.poll();
		var batch = service.detail(Long.parseLong(id));
		org.slf4j.LoggerFactory.getLogger(getClass()).info("Source validation {} {}–{}: {}, gaps {}",
				dataset, start, end, batch.getStatus(), batch.getGapCount());
		assertThat(batch.getSlices()).isNotEmpty();
	}

	private void seed() {
		LocalDate warmup = FIRST.minusDays(100);
		LocalDate until = LAST.plusDays(8);
		Map<String, ObjectNode> calendar = new LinkedHashMap<>();
		for (LocalDate day = warmup; !day.isAfter(until); day = day.plusDays(1)) {
			for (String exchange : List.of("SSE", "SZSE")) {
				calendar.put(exchange + ":" + day, json.createObjectNode().put("is_open", businessDay(day) ? 1 : 0));
			}
		}
		long calendarId = dataset(FIRST, CALENDAR, calendar);
		for (LocalDate day = warmup; !day.isAfter(until); day = day.plusDays(1)) {
			if (!businessDay(day)) continue;
			Map<IngestDataset, Map<String, ObjectNode>> captured = new EnumMap<>(IngestDataset.class);
			for (IngestDataset type : List.of(DAILY, SECURITY, RISK_WARNING, STK_LIMIT, ADJ_FACTOR, SECTOR_MEMBER, INDEX_DAILY)) {
				captured.put(type, new LinkedHashMap<>());
			}
			for (int i = 0; i < 10; i++) {
				String symbol = "60000" + i + ".SH";
				String sector = i < 5 ? "801010.SI" : "801030.SI";
				var ohlc = json.createObjectNode().put("open", 10).put("close", new BigDecimal("10." + (i + 1)))
						.put("high", 11).put("low", 9).put("pre_close", 10).put("amount_yuan", 90000000);
				captured.get(DAILY).put(symbol, ohlc);
				captured.get(SECURITY).put(symbol, json.createObjectNode().put("name", symbol).put("market", "主板")
						.put("list_date", "20200101").put("listing_status", "LISTED"));
				captured.get(RISK_WARNING).put(symbol, json.createObjectNode().put("risk_warning", false));
				captured.get(STK_LIMIT).put(symbol, json.createObjectNode().put("up_limit", 11).put("down_limit", 9));
				captured.get(ADJ_FACTOR).put(symbol, json.createObjectNode().put("adj_factor", 1));
				captured.get(SECTOR_MEMBER).put(sector + ":" + symbol, json.createObjectNode()
						.put("l1_code", sector).put("l1_name", sector).put("ts_code", symbol));
			}
			captured.get(INDEX_DAILY).put("000001.SH", json.createObjectNode().put("open", 3700).put("close", 3701));
			Map<IngestDataset, Long> inputs = new EnumMap<>(IngestDataset.class);
			for (var entry : captured.entrySet()) inputs.put(entry.getKey(), dataset(day, entry.getKey(), entry.getValue()));
			if (!day.isBefore(FIRST) && !day.isAfter(LAST)) {
				inputs.put(CALENDAR, calendarId);
				SnapshotEntity snapshot = new SnapshotEntity();
				snapshot.setBatchId(198L);
				snapshot.setTradeDate(day);
				snapshot.setTargetDate(next(day));
				snapshot.setAvailableAt(LOADED);
				snapshot.setManifest("{\"sector_classification\":\"SW2021\"}");
				snapshots.insert(snapshot);
				inputs.forEach((type, id) -> {
					SnapshotItemEntity item = new SnapshotItemEntity();
					item.setSnapshotId(snapshot.getId());
					item.setDataset(type);
					item.setSliceId(id);
					snapshotItems.insert(item);
				});
				SelectionTaskEntity task = new SelectionTaskEntity();
				task.setSnapshotId(snapshot.getId());
				task.setTargetDate(snapshot.getTargetDate());
				task.setStatus("PENDING");
				tasks.insert(task);
			}
		}
	}

	private long dataset(LocalDate date, IngestDataset kind, Map<String, ObjectNode> payload) {
		IngestSliceEntity slice = new IngestSliceEntity();
		slice.setBatchId(198L);
		slice.setAttempt(1);
		slice.setTradeDate(date);
		slice.setDataset(kind);
		slice.setSource("FIXTURE");
		slice.setCoverage("COMPLETE");
		slice.setExpectedCount(payload.size());
		slice.setReceivedCount(payload.size());
		slice.setSuspendedCount(0);
		slice.setGapCount(0);
		slice.setAvailableAt(LOADED);
		slices.insert(slice);
		List<SourceRecordEntity> records = new ArrayList<>();
		payload.forEach((key, value) -> {
			SourceRecordEntity row = new SourceRecordEntity();
			row.setSliceId(slice.getId());
			row.setBusinessKey(key);
			row.setContentHash("0".repeat(64));
			row.setRawPayload(value.toString());
			row.setPayload(value.toString());
			row.setFirstSeenAt(LOADED);
			row.setAvailableAt(LOADED);
			records.add(row);
		});
		rows.insert(records, 250);
		return slice.getId();
	}

	private static boolean businessDay(LocalDate day) {
		return day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY;
	}

	private static LocalDate next(LocalDate date) {
		LocalDate day = date.plusDays(1);
		while (!businessDay(day)) day = day.plusDays(1);
		return day;
	}

	@Configuration
	@Import({ FactorIngestStoreTest.Config.class, FactorResearchStore.class, FactorResearchServiceImpl.class,
			FactorDailyDataStore.class, DailyResearchInputs.class, DailySelectionEngine.class })
	static class Config {
		@Bean ObjectMapper objectMapper() {
			return new ObjectMapper();
		}

		@Bean FactorResearchWorker worker(FactorResearchStore store, FactorDailyDataStore snapshots,
										  DailyResearchInputs inputs, ObjectMapper mapper) {
			return new FactorResearchWorker(store, snapshots, inputs, mapper, null);
		}
	}

}
