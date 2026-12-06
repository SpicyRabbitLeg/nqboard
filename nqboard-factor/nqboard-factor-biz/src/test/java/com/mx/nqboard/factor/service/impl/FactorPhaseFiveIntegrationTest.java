package com.mx.nqboard.factor.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.factor.api.dto.DailyBacktestDTO;
import com.mx.nqboard.factor.api.dto.ReplayMinuteBackfillDTO;
import com.mx.nqboard.factor.api.entity.FactorAgentJobEntity;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import com.mx.nqboard.factor.api.vo.BacktestFillVO;
import com.mx.nqboard.factor.mapper.FactorAgentJobMapper;
import com.mx.nqboard.factor.mapper.IntradayMinuteMapper;
import com.mx.nqboard.factor.mapper.RuleSignalMapper;
import com.mx.nqboard.factor.utils.FactorHash;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.mx.nqboard.factor.service.impl.TushareIntradaySource.BENCHMARK;
import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringJUnitConfig(FactorPhaseFiveIntegrationTest.Config.class)
@EnabledIfEnvironmentVariable(named = "FACTOR_TEST_JDBC_URL", matches = ".+")
class FactorPhaseFiveIntegrationTest {

	private static final LocalDate D = LocalDate.of(2026, 11, 9);
	private static final LocalDate T = D.plusDays(1);
	private static final LocalDate U = T.plusDays(1);
	private static final LocalDate V = U.plusDays(1);
	private static final LocalDateTime CUTOFF = V.atTime(21, 30);
	private static final long SNAPSHOT = 70001L;
	private static final String STOCK = "600000.SH";
	private static final String NO_MINUTES = "600007.SH";
	private static final List<String> PEERS = List.of("600001.SH", "600002.SH", "600003.SH", "600004.SH", "600005.SH");

	@Autowired private Clock clock;
	@Autowired private FactorResearchServiceImpl service;
	@Autowired private FactorResearchWorker worker;
	@Autowired private FactorDailyDataStore daily;
	@Autowired private DailyResearchInputs inputs;
	@Autowired private ObjectMapper mapper;
	@Autowired private FactorIntradayStore intraday;
	@Autowired private RuleSignalMapper signals;
	@Autowired private IntradayMinuteMapper minutes;
	@Autowired private FactorAgentJobMapper agent;
	@Autowired private FactorResearchStore store;
	@Autowired private ReplayMarketTape tape;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		FactorIngestStoreTest.database(registry);
	}

	@Test
	void assemblesAllGroupsAndReusesTheExactFrozenCutoff() {
		long signalId = archive();
		seedDaily();
		seedMinutes();
		set(CUTOFF);
		DailyBacktestDTO request = request();
		String first = service.submit(request, "phase5").getRunId();
		assertThat(service.submit(request, "phase5").getRunId()).isEqualTo(first);
		worker.backtest();
		var output = service.backtest(Long.parseLong(first));
		assertThat(output.getStatus()).isEqualTo("READY");
		var report = output.getReport();
		assertThat(report.path("results").size()).isEqualTo(5);
		assertThat(report.path("minuteCoverage").path("selected").asInt()).isEqualTo(2);
		assertThat(report.path("minuteCoverage").path("ruleCovered").asInt()).isEqualTo(1);
		assertThat(report.path("minuteCoverage").path("commonTriggered").asInt()).isEqualTo(1);
		assertThat(report.path("commonComparison").has("agentMinusMinute")).isTrue();

		List<BacktestFillVO> rule = trades(first, BacktestGroupEnum.MINUTE_RULE);
		List<BacktestFillVO> reviewed = trades(first, BacktestGroupEnum.AGENT_REVIEW);
		assertThat(buys(rule)).isNotEmpty().first().satisfies(row -> {
			assertThat(row.getTrace().path("executionAt").asText()).contains("09:47");
			assertThat(row.getTrace().path("ruleSignalId").asText()).isEqualTo(Long.toString(signalId));
		});
		assertThat(buys(reviewed)).isNotEmpty().first().satisfies(row -> {
			assertThat(row.getTrace().path("executionAt").asText()).contains("09:48");
			assertThat(row.getTrace().path("workflowRunId").asText()).isEqualTo("phase5-workflow-fixture");
		});
		assertThat(rule).anyMatch(row -> "SELL_LIMIT_DOWN".equals(row.getReason()) && row.getTradeDate().equals(U));
		assertThat(rule).anyMatch(row -> "PARTIAL_FILL".equals(row.getReason()) && row.getQuantity() == 300);
		assertThat(rule).anyMatch(row -> "SELL".equals(row.getSide()) && row.getQuantity() > 0
				&& row.getTradeDate().equals(V));

		request.setRequestId(UUID.randomUUID().toString());
		request.setCutoffAt(output.getCutoffAt());
		set(CUTOFF.plusHours(1));
		String repeated = service.submit(request, "phase5").getRunId();
		worker.backtest();
		assertThat(service.backtest(Long.parseLong(repeated)).getReport()).isEqualTo(report);
		assertThat(signature(trades(repeated, BacktestGroupEnum.MINUTE_RULE))).containsExactlyElementsOf(signature(rule));
	}

	private static List<List<Object>> signature(List<BacktestFillVO> fills) {
		return fills.stream().map(row -> java.util.Arrays.<Object>asList(row.getSide(), row.getTradeDate(), row.getQuantity(),
				row.getPrice(), row.getFee(), row.getAdjustment(), row.getReason(), row.getTrace())).toList();
	}

	@Test
	void archivesOneHistoricalMinuteOnceAndExposesItOnlyAfterItsCaptureCutoff() {
		LocalDate day = D.minusWeeks(3);
		set(CUTOFF);
		TushareClient client = mock(TushareClient.class);
		when(client.fetch(eq("stk_mins"), any(), any(), any())).thenReturn(List.of(mapper.createObjectNode()
				.put("ts_code", STOCK).put("trade_time", day + " 09:31:00").put("open", 10)
				.put("high", 10.05).put("low", 9.98).put("close", 10.03).put("vol", 1000).put("amount", 10010)));
		var importer = new ReplayMinuteArchiveServiceImpl(client, intraday, store, mapper);
		var request = new ReplayMinuteBackfillDTO();
		request.setTradeDate(day);
		request.setStockCode(STOCK);
		request.setAsset("STOCK");
		assertThat(importer.archive(request).getReceived()).isEqualTo(1);
		assertThat(importer.archive(request).getStatus()).isEqualTo("READY");
		assertThat(tape.bars(day, java.util.Set.of(STOCK), CUTOFF.minusSeconds(1))).isEmpty();
		var visible = tape.bars(day, java.util.Set.of(STOCK), CUTOFF).get(STOCK);
		assertThat(visible).hasSize(1);
		assertThat(visible.get(day.atTime(9, 31)).getVisibleAt()).isEqualTo(day.atTime(9, 31));
		assertThat(visible.get(day.atTime(9, 31)).historical()).isTrue();
	}

	private List<BacktestFillVO> trades(String run, BacktestGroupEnum group) {
		var page = new Page<com.mx.nqboard.factor.api.entity.BacktestFillEntity>(1, 200);
		page.addOrder(com.baomidou.mybatisplus.core.metadata.OrderItem.asc("id"));
		return service.fills(page, Long.parseLong(run), group.name(), null).getRecords();
	}

	private static List<BacktestFillVO> buys(List<BacktestFillVO> rows) {
		return rows.stream().filter(row -> "BUY".equals(row.getSide()) && row.getQuantity() > 0).toList();
	}

	private DailyBacktestDTO request() {
		var request = new DailyBacktestDTO();
		request.setStartDate(D);
		request.setEndDate(D);
		request.setInitialCash(decimal("100000"));
		request.setGroups(List.of(BacktestGroupEnum.values()));
		request.setRequestId(UUID.randomUUID().toString());
		return request;
	}

	private void seedDaily() {
		SnapshotEntity snapshot = new SnapshotEntity();
		snapshot.setId(SNAPSHOT);
		snapshot.setTradeDate(D);
		snapshot.setTargetDate(T);
		when(daily.snapshot(eq(D), any())).thenReturn(snapshot);
		var session = mock(DailyResearchInputs.Session.class);
		when(inputs.open(eq(D), eq(D), any())).thenReturn(session);
		var dates = new TreeMap<LocalDate, Boolean>();
		dates.put(D, true);
		dates.put(T, true);
		dates.put(U, true);
		dates.put(V, true);
		when(session.calendar()).thenReturn(new FactorDailyDataStore.Calendar(dates));
		when(session.manifest()).thenAnswer(new org.mockito.stubbing.Answer<Map<String, String>>() {
			private Map<String, String> manifest = new LinkedHashMap<>();
			@Override public Map<String, String> answer(org.mockito.invocation.InvocationOnMock ignored) { return manifest; }
		});
		when(session.select(snapshot)).thenReturn(ranking());
		when(session.actions(any())).thenReturn(Map.of());
		when(session.trade(D)).thenReturn(market("10.10", "10.00"));
		when(session.trade(T)).thenReturn(market("10.20", "10.22"));
		when(session.trade(U)).thenReturn(market("9.00", "9.00"));
		when(session.trade(V)).thenReturn(market("10.70", "10.90"));
	}

	private DailySelectionEngine.Result ranking() {
		var ranked = new ArrayList<DailySelectionEngine.Rank>();
		ranked.add(rank(STOCK, 1));
		ranked.add(rank(NO_MINUTES, 2));
		for (String item : PEERS) ranked.add(rank(item, ranked.size() + 1));
		return new DailySelectionEngine.Result(true, "NORMAL", null, 4, List.of(STOCK, NO_MINUTES), List.of(PEERS.get(0)),
				List.of(STOCK, NO_MINUTES, PEERS.get(0)), ranked, Map.of());
	}

	private DailySelectionEngine.Rank rank(String stock, int order) {
		return new DailySelectionEngine.Rank("STOCK", stock, "801780.SI", "ELIGIBLE", order, decimal("1"),
				Map.of("averageAmount", decimal("22000000")));
	}

	private DailyResearchInputs.TradeDay market(String open, String close) {
		Map<String, FactorDailyDataStore.Bar> bars = new LinkedHashMap<>();
		Map<String, FactorDailyDataStore.Row> limits = new LinkedHashMap<>();
		Map<String, FactorDailyDataStore.Row> adjustment = new LinkedHashMap<>();
		List<String> stocks = new ArrayList<>(PEERS);
		stocks.addAll(List.of(STOCK, NO_MINUTES));
		for (String stock : stocks) {
			long id = Long.parseLong(stock.substring(0, 6));
			bars.put(stock, new FactorDailyDataStore.Bar(id, decimal(open), decimal(open).max(decimal(close)),
					decimal(open).min(decimal(close)), decimal(close), decimal("10"), decimal("2200000")));
			limits.put(stock, new FactorDailyDataStore.Row(id + 1, mapper.createObjectNode().put("down_limit", 9).put("up_limit", 12)));
			adjustment.put(stock, new FactorDailyDataStore.Row(id + 2, mapper.createObjectNode().put("adj_factor", 1)));
		}
		return new DailyResearchInputs.TradeDay(true, bars, limits, adjustment, decimal("3000"), decimal("3000"));
	}

	private long archive() {
		set(T.atTime(8, 30));
		String lease = intraday.claim(T);
		var card = new ScenarioCardEntity();
		card.setSelectionRunId(70001L);
		card.setSnapshotId(SNAPSHOT);
		card.setSelectionDate(D);
		card.setTargetDate(T);
		card.setStockCode(STOCK);
		card.setStockName("回放样本");
		card.setSectorCode("801780.SI");
		var plan = mapper.createObjectNode().put("benchmarkClose", 3000);
		var peers = plan.putArray("peers");
		PEERS.forEach(code -> peers.addObject().put("code", code).put("lastClose", 10));
		card.setPlan(plan.toString());
		intraday.create(lease, card, T.atTime(8, 30), mapper.createObjectNode());
		intraday.release(T, lease);

		set(T.atTime(9, 46, 10));
		lease = intraday.claim(T);
		var evidence = mapper.createObjectNode().put("pullbackLow", decimal("9.98"));
		intraday.transition(lease, card, "AUCTION_CALIBRATION", "ACTIVE", T.atTime(9, 29), evidence);
		intraday.trigger(lease, card, new IntradayVwapRule.Result("TRIGGERED", T.atTime(9, 46), decimal("10.12"),
				T.atTime(9, 45), decimal("9.98"), null, List.of()), evidence);
		intraday.release(T, lease);
		var signal = signals.selectOne(lambdaQuery(RuleSignalEntity.class).eq(RuleSignalEntity::getCardId, card.getId()));
		var review = new FactorAgentJobEntity();
		review.setTargetId(signal.getId());
		review.setTask(FactorAgentContract.REVIEW);
		review.setCardVersion(signal.getCardVersion());
		review.setTargetDate(T);
		review.setStatus("CONFIRMED");
		review.setRequest("{}");
		review.setDeployment("{}");
		review.setAttemptCount(1);
		review.setAvailableAt(T.atTime(9, 46, 10));
		review.setDeadline(T.atTime(9, 47, 10));
		review.setReturnedAt(T.atTime(9, 47, 2));
		review.setFinishedAt(T.atTime(9, 47, 3));
		review.setWorkflowRunId("phase5-workflow-fixture");
		agent.insert(review);
		return signal.getId();
	}

	private void seedMinutes() {
		List<IntradayMinuteEntity> quotes = new ArrayList<>();
		for (LocalDateTime end : IntradayVwapRule.minutes(T, T.atTime(9, 52))) {
			String close = end.getMinute() == 45 ? "10.01" : end.getMinute() == 46 ? "10.12" : "10.10";
			String low = end.getMinute() == 45 ? "9.98" : "10.00";
			String high = end.getMinute() == 45 ? "10.04" : "10.22";
			quotes.add(minute(STOCK, end, close, high, low, end.getMinute() >= 48 ? 3000 : 100, 1000));
			for (String peer : PEERS) quotes.add(minute(peer, end, "10.30", "10.30", "10.00", 100, 1030));
			quotes.add(minute(BENCHMARK, end, "3001", "3002", "3000", 100, 300100));
		}
		minutes.insert(quotes, 200);
	}

	private IntradayMinuteEntity minute(String code, LocalDateTime end, String close, String high, String low, int vol, int amount) {
		var row = new IntradayMinuteEntity();
		row.setStockCode(code);
		row.setMinuteEnd(end);
		row.setAvailableAt(end.plusSeconds(5));
		row.setSource(BENCHMARK.equals(code) ? "rt_idx_min" : "rt_min");
		row.setContentHash(FactorHash.sha256(code + end));
		row.setOpenPrice(decimal(close));
		row.setHighPrice(decimal(high));
		row.setLowPrice(decimal(low));
		row.setClosePrice(decimal(close));
		row.setVolume(BigDecimal.valueOf(vol));
		row.setAmount(BigDecimal.valueOf(amount));
		return row;
	}

	private void set(LocalDateTime value) {
		when(clock.instant()).thenReturn(value.atZone(SHANGHAI).toInstant());
	}

	static BigDecimal decimal(String value) {
		return new BigDecimal(value);
	}

	@Configuration
	@Import({FactorPhaseThreeIntegrationTest.Config.class, FactorResearchServiceImpl.class, ReplayMarketTape.class,
			PortfolioReplayWorker.class})
	static class Config {

		@Bean
		DailyResearchInputs replayInputs() {
			return mock(DailyResearchInputs.class);
		}

		@Bean
		FactorResearchWorker replayWorker(FactorResearchStore store, FactorDailyDataStore data, DailyResearchInputs inputs,
				ObjectMapper mapper, PortfolioReplayWorker replay) {
			return new FactorResearchWorker(store, data, inputs, mapper, replay);
		}

	}

}
