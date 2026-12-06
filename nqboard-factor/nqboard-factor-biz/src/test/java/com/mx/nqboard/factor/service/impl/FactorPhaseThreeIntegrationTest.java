package com.mx.nqboard.factor.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.dto.IntradayQueryDTO;
import com.mx.nqboard.factor.api.dto.ScenarioCardQueryDTO;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import com.mx.nqboard.factor.mapper.IntradayMinuteMapper;
import com.mx.nqboard.factor.mapper.RankItemMapper;
import com.mx.nqboard.factor.mapper.SelectionRunMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.mx.nqboard.factor.api.enums.IngestDataset.DAILY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.INDEX_DAILY;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.DATE;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.INDEX;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.PEERS;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.STOCK;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.decimal;
import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author SpicyRabbitLeg
 */
@SpringJUnitConfig(FactorPhaseThreeIntegrationTest.Config.class)
@EnabledIfEnvironmentVariable(named = "FACTOR_TEST_JDBC_URL", matches = ".+")
class FactorPhaseThreeIntegrationTest {

	@Autowired private Clock clock;
	@Autowired private FactorResearchStore time;
	@Autowired private FactorIntradayStore store;
	@Autowired private FactorIntradayQueryServiceImpl query;
	@Autowired private FactorDailyDataStore daily;
	@Autowired private SelectionRunMapper runs;
	@Autowired private RankItemMapper ranks;
	@Autowired private IntradayMinuteMapper minutes;
	@Autowired private ObjectMapper json;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		FactorIngestStoreTest.database(registry);
	}

	@Test
	void replaysWeekendEvidenceThenTriggersAndInvalidatesOnceDespiteDuplicates() {
		TushareClient client = mock(TushareClient.class);
		when(client.fetch(eq("anns_d"), anyMap(), anyString(), any(Runnable.class))).thenAnswer(call -> {
			Map<String, String> params = call.getArgument(1);
			String day = DATE.minusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE);
			if (!day.equals(params.get("ann_date"))) {
				return List.of();
			}
			return List.of(json.createObjectNode().put("ts_code", STOCK).put("ann_date", day)
					.put("url", "https://example.org/weekend").put("title", "周末可见公告")
					.put("rec_time", DATE.minusDays(1) + " 10:00:00"),
					json.createObjectNode().put("ts_code", STOCK).put("ann_date", day)
							.put("url", "https://example.org/delayed").put("title", "盘前初稿后才可见")
							.put("rec_time", DATE + " 09:24:00"));
		});
		when(client.fetch(eq("suspend_d"), anyMap(), anyString(), any(Runnable.class))).thenReturn(List.of());
		when(client.fetch(eq("stk_auction"), anyMap(), anyString(), any(Runnable.class)))
				.thenThrow(new TushareClient.SourceFailure("PERMISSION_DENIED"));
		Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> feed = IntradayVwapRuleTest.fixture(DATE.atTime(9, 47));
		feed.get(DATE.atTime(9, 47)).put(STOCK, IntradayVwapRuleTest.quote(STOCK, "10.10", "9.91", "10.03", "1000"));
		when(client.fetch(eq("rt_min"), anyMap(), anyString(), any(Runnable.class))).thenAnswer(call -> {
			Map<String, String> params = call.getArgument(1);
			return sourceRows(feed, List.of(params.get("ts_code").split(",")));
		});
		when(client.fetch(eq("rt_idx_min"), anyMap(), anyString(), any(Runnable.class)))
				.thenAnswer(call -> sourceRows(feed, List.of(INDEX)));
		var worker = new FactorIntradayWorker(store, daily, time, new TushareIntradaySource(client, time), json);
		when(daily.calendar(eq(DATE), eq(DATE), any())).thenReturn(new FactorDailyDataStore.Calendar(
				new TreeMap<>(Map.of(DATE, true))));

		set(DATE.minusDays(1).atTime(17, 0));
		worker.pollNews();
		set(DATE.atTime(8, 30, 4));
		worker.poll();
		assertThat(query.status(DATE).getStatus()).isEqualTo("WAITING_SELECTION");

		set(DATE.atTime(8, 31, 5));
		long selection = seed();
		worker.poll();
		var filter = new ScenarioCardQueryDTO();
		filter.setSelectionRunId(selection);
		filter.setStockCode(STOCK);
		var card = query.cards(new Page<>(1, 20), filter).getRecords().get(0);
		long cardId = Long.parseLong(card.getCardId());
		var firstVersion = query.card(cardId, 1);
		assertThat(firstVersion.getVersion().getCutoff().toLocalDateTime()).isEqualTo(DATE.atTime(8, 31, 5));
		assertThat(firstVersion.getVersion().getEvidence().path("late").asBoolean()).isTrue();
		assertThat(firstVersion.getVersion().getEvidence().path("announcements")).hasSize(1);
		assertThat(firstVersion.getPlan().path("peers")).hasSize(5);
		assertThat(firstVersion.getPlan().path("peers").toString()).doesNotContain(STOCK);

		set(DATE.atTime(9, 26, 1));
		worker.poll();
		var auction = query.card(cardId, null);
		assertThat(auction.getStatus()).isEqualTo("OBSERVING");
		assertThat(auction.getVersion().getEvidence().path("auctionStatus").asText()).isEqualTo("UNCONFIRMED");
		assertThat(auction.getVersion().getEvidence().path("announcements")).hasSize(2);
		assertThat(query.card(cardId, 1).getVersion().getEvidence().path("announcements")).hasSize(1);

		long previousCursor = Long.parseLong(query.changes(0, 100).getNextCursor());
		for (LocalDateTime minute : IntradayVwapRule.minutes(DATE, DATE.atTime(9, 47))) {
			set(minute.plusSeconds(9));
			worker.poll();
			worker.poll();
		}
		IntradayQueryDTO signalFilter = new IntradayQueryDTO();
		signalFilter.setTargetDate(DATE);
		var rows = query.signals(new Page<>(1, 20), signalFilter);
		assertThat(rows.getTotal()).isEqualTo(1);
		var signal = query.signal(Long.parseLong(rows.getRecords().get(0).getSignalId()));
		assertThat(signal.getStatus()).isEqualTo("RULE_INVALIDATED");
		assertThat(signal.getTriggerMinute().toLocalDateTime()).isEqualTo(DATE.atTime(9, 46));
		assertThat(signal.getEvidence().path("confirmedBy").asText()).isEqualTo("CLOSED_MINUTES_AND_PEERS");
		assertThat(signal.getEvidence().path("minutes")).hasSize(16);
		assertThat(signal.getInvalidation().path("reason").asText()).isEqualTo("POST_TRIGGER_LOWER_LOW");

		var changes = query.changes(previousCursor, 1);
		assertThat(changes.isHasMore()).isTrue();
		assertThat(changes.getItems().get(0).getChangeType()).isEqualTo("CREATED");
		var tail = query.changes(Long.parseLong(changes.getNextCursor()), 1);
		assertThat(tail.isHasMore()).isFalse();
		assertThat(tail.getItems().get(0).getChangeType()).isEqualTo("INVALIDATED");
		assertThat(minutes.selectCount(lambdaQuery(IntradayMinuteEntity.class).eq(IntradayMinuteEntity::getStockCode, STOCK)
				.eq(IntradayMinuteEntity::getMinuteEnd, DATE.atTime(9, 46)))).isEqualTo(1);
	}

	@Test
	void rejectsExpiredLeaseAndKeepsLateBarsForAuditWithoutAdmittingThemToReplay() {
		var date = DATE.plusDays(1);
		set(date.atTime(9, 31));
		String first = store.claim(date);
		assertThat(store.claim(date)).isNull();
		set(date.atTime(9, 34));
		String renewed = store.claim(date);
		assertThat(renewed).isNotNull().isNotEqualTo(first);
		var raw = json.createObjectNode().put("ts_code", STOCK).put("time", date + " 09:31:00")
				.put("open", 10).put("close", 10).put("high", 10).put("low", 10).put("vol", 100).put("amount", 1000);
		var row = TushareIntradaySource.minute(date, time.now(), java.util.Set.of(STOCK), "rt_min_daily", raw);
		assertThatThrownBy(() -> store.saveMinutes(date, first, List.of(row))).isInstanceOf(IllegalStateException.class);
		store.saveMinutes(date, renewed, List.of(row));
		assertThat(store.observations(date, List.of(STOCK), time.now())).isEmpty();
		assertThat(minutes.selectCount(lambdaQuery(IntradayMinuteEntity.class).eq(IntradayMinuteEntity::getContentHash,
				row.getContentHash()))).isEqualTo(1);
		store.release(date, renewed);
	}

	private long seed() {
		SelectionRunEntity run = new SelectionRunEntity();
		run.setSnapshotId(30007L);
		run.setStrategyVersion(DailySelectionEngine.VERSION);
		run.setTradeDate(DATE.minusDays(3));
		run.setTargetDate(DATE);
		run.setStatus("READY");
		run.setGateStatus("NORMAL");
		run.setSelectedCount(1);
		run.setDetail("{}");
		run.setCreateTime(DATE.minusDays(3).atTime(21, 0));
		runs.insert(run);
		List<String> candidates = new ArrayList<>(List.of(STOCK));
		candidates.addAll(PEERS.keySet().stream().sorted().toList());
		int order = 1;
		Map<String, FactorDailyDataStore.Bar> prices = new HashMap<>();
		for (String code : candidates) {
			RankItemEntity item = new RankItemEntity();
			item.setRunId(run.getId());
			item.setKind("STOCK");
			item.setObjectCode(code);
			item.setSectorCode("801780.SI");
			item.setSelectionStatus(order == 1 ? "SELECTED" : order == 2 ? "NEAR_MISS" : "ELIGIBLE");
			item.setRankNo(order++);
			item.setDetail("{\"name\":\"测试证券\"}");
			ranks.insert(item);
			prices.put(code, dailyBar(order + 100L, "10", order + "000"));
		}

		IngestSliceEntity stocks = new IngestSliceEntity();
		IngestSliceEntity index = new IngestSliceEntity();
		when(daily.snapshotInputs(run.getSnapshotId())).thenReturn(Map.of(DAILY, stocks, INDEX_DAILY, index));
		when(daily.bars(stocks)).thenReturn(prices);
		when(daily.bars(index)).thenReturn(Map.of(INDEX, dailyBar(777L, "3000", "300000")));
		return run.getId();
	}

	private static FactorDailyDataStore.Bar dailyBar(long id, String price, String amount) {
		var value = decimal(price);
		return new FactorDailyDataStore.Bar(id, value, value, value, value, value, decimal(amount));
	}

	private List<ObjectNode> sourceRows(Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> feed, List<String> symbols) {
		LocalDateTime minute = time.now().withSecond(0).withNano(0);
		Map<String, IntradayVwapRule.Quote> bars = feed.getOrDefault(minute, Map.of());
		return symbols.stream().filter(bars::containsKey).map(symbol -> {
			var bar = bars.get(symbol);
			return json.createObjectNode().put("ts_code", symbol).put("time", minute.toString())
					.put("open", bar.getClose()).put("close", bar.getClose()).put("high", bar.getHigh())
					.put("low", bar.getLow()).put("vol", bar.getVolume()).put("amount", bar.getAmount());
		}).toList();
	}

	private void set(LocalDateTime dateTime) {
		when(clock.instant()).thenReturn(dateTime.atZone(SHANGHAI).toInstant());
	}

	@Configuration
	@Import({FactorIngestStoreTest.Config.class, FactorResearchStore.class, FactorIntradayStore.class,
			FactorIntradayQueryServiceImpl.class, FactorSignalFeed.class, FactorAgentStore.class,
			FactorAgentContract.class, com.mx.nqboard.factor.config.FactorAgentProperties.class})
	static class Config {

		@Bean
		ObjectMapper objectMapper() {
			return new ObjectMapper().findAndRegisterModules();
		}

		@Bean
		FactorDailyDataStore dailyDataStore() {
			return mock(FactorDailyDataStore.class);
		}

	}

}
