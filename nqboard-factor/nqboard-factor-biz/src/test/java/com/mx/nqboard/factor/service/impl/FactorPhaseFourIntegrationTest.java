package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.entity.FactorAgentAttemptEntity;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.config.FactorAgentProperties;
import com.mx.nqboard.factor.mapper.FactorAgentAttemptMapper;
import com.mx.nqboard.factor.mapper.RuleSignalMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.mx.nqboard.factor.service.impl.FactorAgentContract.REVIEW;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.DATE;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.INDEX;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.PEERS;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.STOCK;
import static com.mx.nqboard.factor.service.impl.IntradayVwapRuleTest.decimal;
import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * @author SpicyRabbitLeg
 */
@SpringJUnitConfig(FactorPhaseThreeIntegrationTest.Config.class)
@EnabledIfEnvironmentVariable(named = "FACTOR_TEST_JDBC_URL", matches = ".+")
class FactorPhaseFourIntegrationTest {

	@Autowired private Clock clock;
	@Autowired private FactorResearchStore time;
	@Autowired private FactorIntradayStore intraday;
	@Autowired private FactorIntradayQueryServiceImpl query;
	@Autowired private FactorAgentStore agent;
	@Autowired private FactorAgentContract contract;
	@Autowired private FactorAgentProperties properties;
	@Autowired private FactorAgentAttemptMapper attempts;
	@Autowired private RuleSignalMapper signals;
	@Autowired private ObjectMapper json;

	private HttpServer server;
	private FactorAgentWorker worker;
	private final AtomicInteger calls = new AtomicInteger();
	private final AtomicReference<String> mode = new AtomicReference<>("ok");
	private final AtomicReference<JsonNode> lastRequest = new AtomicReference<>();

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		FactorIngestStoreTest.database(registry);
	}

	@BeforeEach
	void connectStub() throws IOException {
		calls.set(0);
		mode.set("ok");
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/workflows/run", this::dify);
		server.start();
		properties.setEnabled(true);
		properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
		properties.setApiKey("fixture-factor-app");
		properties.setExpectedWorkflowId("workflow-fixture");
		properties.setMaxAttempts(2);
		properties.setRequestTimeoutSeconds(15);
		worker = new FactorAgentWorker(agent, intraday, time, new FactorDifyClient(properties, contract, json), contract);
	}

	@AfterEach
	void disconnect() {
		properties.setEnabled(false);
		server.stop(0);
	}

	@Test
	void archivesCardAndSignalAndPublishesConfirmationOnce() {
		LocalDate date = DATE.plusWeeks(1);
		var card = seed(date);
		long signal = signal(card);
		worker.pollSignals();
		worker.verifySignals();
		worker.pollSignals();
		worker.verifySignals();

		var detail = query.signal(signal);
		assertThat(detail.getStatus()).isEqualTo("RULE_TRIGGERED");
		assertThat(detail.getAgent().getStatus()).isEqualTo("CONFIRMED");
		assertThat(detail.getAgent().getWorkflowRunId()).isEqualTo("run-fixture");
		assertThat(detail.getAgent().getResult().path("decision").asText()).isEqualTo("CONFIRM");
		assertThat(detail.getAgent().getReferences()).hasSize(1);
		assertThat(query.card(card.getId(), 1).getVersion().getAgent().getStatus()).isEqualTo("COMPLETED");
		assertThat(query.changes(0, 100).getItems().stream().filter(item -> item.getSignal().getSignalId().equals("" + signal))
				.map(item -> item.getChangeType()).toList()).containsExactly("CREATED", "AGENT_CONFIRMED");
		assertThat(calls.get()).isEqualTo(2);
	}

	@Test
	void waitsForTheNextBarThenRejectsTheModelConfirmationWhenPriceBreaks() {
		LocalDate date = DATE.plusWeeks(2);
		var card = seed(date);
		long signal = signal(card);
		set(date.atTime(9, 47, 2));
		worker.pollSignals();
		worker.verifySignals();
		assertThat(query.signal(signal).getAgent().getErrorCode()).isEqualTo("WAIT_FOR_BAR");

		set(date.atTime(9, 47, 5));
		String lease = intraday.claim(date);
		IntradayMinuteEntity lower = TushareIntradaySource.minute(date, time.now(), Set.of(STOCK), "rt_min",
				json.createObjectNode().put("ts_code", STOCK).put("time", date + " 09:47:00").put("open", 10)
						.put("high", 10.1).put("low", 9.8).put("close", 9.92).put("vol", 100).put("amount", 990));
		intraday.saveMinutes(date, lease, List.of(lower));
		intraday.release(date, lease);
		worker.verifySignals();

		var detail = query.signal(signal);
		assertThat(detail.getAgent().getStatus()).isEqualTo("EXPIRED");
		assertThat(detail.getAgent().getErrorCode()).isEqualTo("PRICE_INVALIDATED");
		assertThat(detail.getAgent().getResult().path("decision").asText()).isEqualTo("CONFIRM");
		assertThat(query.changes(0, 100).getItems().stream().filter(item -> item.getSignal().getSignalId().equals("" + signal))
				.map(item -> item.getChangeType()).toList()).containsExactly("CREATED", "AGENT_EXPIRED");
	}

	@Test
	void retriesRateLimitWithinDeadlineAndRejectsOutOfScopeCitation() {
		LocalDate date = DATE.plusWeeks(3);
		var card = seed(date);
		long signal = signal(card);
		mode.set("limited");
		worker.pollSignals();
		assertThat(query.signal(signal).getAgent().getStatus()).isEqualTo("QUEUED");
		assertThat(query.signal(signal).getAgent().getErrorCode()).isEqualTo("DIFY_RATE_LIMIT");
		mode.set("outside");
		set(date.atTime(9, 46, 13));
		worker.pollSignals();
		worker.verifySignals();

		var detail = query.signal(signal);
		assertThat(detail.getAgent().getStatus()).isEqualTo("FAILED");
		assertThat(detail.getAgent().getErrorCode()).isEqualTo("EVIDENCE_OUT_OF_SCOPE");
		assertThat(detail.getStatus()).isEqualTo("RULE_TRIGGERED");
		assertThat(attempts.selectList(lambdaQuery(FactorAgentAttemptEntity.class)
				.eq(FactorAgentAttemptEntity::getJobId, Long.parseLong(detail.getAgent().getJobId()))
				.orderByAsc(FactorAgentAttemptEntity::getAttemptNo))).extracting(FactorAgentAttemptEntity::getErrorCode)
				.containsExactly("DIFY_RATE_LIMIT", "EVIDENCE_OUT_OF_SCOPE");
	}

	@Test
	void recoversClaimAfterWorkerLossAndArchivesAResponseReceivedTooLate() {
		LocalDate date = DATE.plusWeeks(4);
		var card = seed(date);
		long signal = signal(card);
		var old = agent.claim(REVIEW);
		set(date.atTime(9, 46, 40));
		var resumed = agent.claim(REVIEW);
		assertThat(resumed.getId()).isEqualTo(old.getId());
		assertThat(resumed.getAttemptCount()).isEqualTo(2);
		assertThat(resumed.getLeaseToken()).isNotEqualTo(old.getLeaseToken());

		JsonNode output = output(contract.parse(resumed.getRequest()));
		var reply = new FactorDifyClient.Response("late-fixture", output.toString(), null, false);
		agent.capture(old, reply, output, null, time.now());
		assertThat(query.signal(signal).getAgent().getStatus()).isEqualTo("RUNNING");
		set(date.atTime(9, 47, 11));
		agent.capture(resumed, reply, output, null, time.now());
		worker.verifySignals();

		var detail = query.signal(signal);
		assertThat(detail.getAgent().getStatus()).isEqualTo("EXPIRED");
		assertThat(detail.getAgent().getErrorCode()).isEqualTo("REVIEW_DEADLINE");
		assertThat(detail.getAgent().getWorkflowRunId()).isEqualTo("late-fixture");
		assertThat(detail.getAgent().getResult().path("decision").asText()).isEqualTo("CONFIRM");
		assertThat(attempts.selectList(lambdaQuery(FactorAgentAttemptEntity.class)
				.eq(FactorAgentAttemptEntity::getJobId, resumed.getId()).orderByAsc(FactorAgentAttemptEntity::getAttemptNo)))
				.extracting(FactorAgentAttemptEntity::getStatus).containsExactly("ABANDONED", "RETURNED");
	}

	@Test
	void timesOutSlowDifyWithoutChangingTheRuleSignal() {
		properties.setRequestTimeoutSeconds(1);
		properties.setMaxAttempts(1);
		long signal = signal(seed(DATE.plusWeeks(5)));
		mode.set("timeout");
		worker.pollSignals();
		assertThat(query.signal(signal).getAgent().getErrorCode()).isEqualTo("DIFY_TIMEOUT");
		assertThat(query.signal(signal).getAgent().getStatus()).isEqualTo("FAILED");
		assertThat(query.signal(signal).getStatus()).isEqualTo("RULE_TRIGGERED");
	}

	private ScenarioCardEntity seed(LocalDate date) {
		set(date.atTime(8, 31));
		String lease = intraday.claim(date);
		ScenarioCardEntity card = new ScenarioCardEntity();
		card.setSelectionRunId(600000L + date.getDayOfYear());
		card.setSnapshotId(17L);
		card.setSelectionDate(date.minusDays(3));
		card.setTargetDate(date);
		card.setStockCode(STOCK);
		card.setStockName("样本证券");
		ObjectNode plan = json.createObjectNode().put("rankItemId", "17").put("benchmarkCode", INDEX).put("benchmarkClose", 3000);
		plan.putObject("selectionFactors").put("rank", 1);
		plan.set("peers", json.valueToTree(PEERS.entrySet().stream().map(entry ->
				java.util.Map.of("code", entry.getKey(), "lastClose", entry.getValue())).toList()));
		card.setPlan(plan.toString());

		ObjectNode detail = json.createObjectNode().put("generatedAt", time.now().toString());
		var notices = detail.putArray("announcements");
		notices.addObject().put("id", "101").put("title", "已公开公告").put("availableAt", date.atTime(8, 28).toString());
		notices.addObject().put("id", "102").put("title", "08:30 后才可见").put("availableAt", date.atTime(8, 31).toString());
		intraday.create(lease, card, time.now(), detail);
		intraday.release(date, lease);
		worker.pollCards();
		assertThat(lastRequest.get().path("evidence").toString()).contains("notice:101").doesNotContain("notice:102");
		return card;
	}

	private long signal(ScenarioCardEntity card) {
		LocalDate date = card.getTargetDate();
		set(date.atTime(9, 46, 10));
		String lease = intraday.claim(date);
		JsonNode plan = jsonRead(card.getPlan());
		ObjectNode evidence = json.createObjectNode().put("pullbackLow", decimal("9.98"))
				.put("triggerMinute", date.atTime(9, 46).toString()).put("confirmedBy", "OPEN_AUCTION");
		evidence.set("plan", plan);
		var strength = evidence.putObject("strength").put("valid", 5).put("total", 5)
				.put("positive", 5).put("benchmarkBarId", "312").put("benchmark", decimal("0.001"));
		strength.putObject("barIds").put("600001.SH", "994");
		strength.putObject("peerReturns").put("600001.SH", decimal("0.02"));
		evidence.putArray("minutes").addObject().put("barId", "213").put("minute", date.atTime(9, 46).toString());
		intraday.transition(lease, card, "AUCTION_CALIBRATION", "ACTIVE", time.now(), evidence);
		intraday.trigger(lease, card, new IntradayVwapRule.Result("TRIGGERED", date.atTime(9, 46),
				decimal("10.12"), date.atTime(9, 45), decimal("9.98"), null, List.of()), evidence);
		intraday.release(date, lease);
		return signals.selectOne(lambdaQuery(com.mx.nqboard.factor.api.entity.RuleSignalEntity.class)
				.eq(com.mx.nqboard.factor.api.entity.RuleSignalEntity::getCardId, card.getId())).getId();
	}

	private JsonNode jsonRead(String value) {
		return contract.parse(value);
	}

	private void dify(HttpExchange exchange) throws IOException {
		try (exchange) {
			calls.incrementAndGet();
			if (!"POST".equals(exchange.getRequestMethod())
					|| !"Bearer fixture-factor-app".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
				exchange.sendResponseHeaders(401, -1);
				return;
			}
			JsonNode body = json.readTree(exchange.getRequestBody());
			if (!"blocking".equals(body.path("response_mode").asText()) || !"nqboard-factor".equals(body.path("user").asText())) {
				exchange.sendResponseHeaders(400, -1);
				return;
			}
			JsonNode payload = contract.parse(body.path("inputs").path("payload").asText());
			lastRequest.set(payload);
			if ("limited".equals(mode.get())) {
				exchange.sendResponseHeaders(429, -1);
				return;
			}
			if ("timeout".equals(mode.get())) {
				try {
					Thread.sleep(1500);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				return;
			}
			ObjectNode response = json.createObjectNode().put("workflow_run_id", "run-fixture");
			response.putObject("data").put("workflow_id", "workflow-fixture").put("status", "succeeded")
					.putObject("outputs").put("result", output(payload).toString());
			byte[] bytes = response.toString().getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, bytes.length);
			exchange.getResponseBody().write(bytes);
		}
	}

	private ObjectNode output(JsonNode payload) {
		ObjectNode response = json.createObjectNode();
		for (String field : List.of("schema_version", "task", "card_id", "card_version", "snapshot_id")) {
			response.set(field, payload.path(field));
		}
		response.putArray("evidence_ids").add("outside".equals(mode.get()) ? "notice:out-of-scope" : "rank:17");
		response.putArray("counter_evidence_ids");
		if (REVIEW.equals(payload.path("task").asText())) {
			response.set("event_id", payload.path("event_id"));
			response.put("decision", "CONFIRM").put("reason", "场景样本").put("invalidation", "跌破回踩低点");
		}
		else {
			response.put("summary", "盘前公告与选股依据").putArray("claims").add("固定证据");
			response.putArray("counterclaims");
		}
		return response;
	}

	private void set(LocalDateTime dateTime) {
		when(clock.instant()).thenReturn(dateTime.atZone(SHANGHAI).toInstant());
	}

}
