package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.mx.nqboard.factor.api.entity.FactorAgentJobEntity;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static com.mx.nqboard.factor.service.impl.FactorAgentContract.PREPARE;
import static com.mx.nqboard.factor.service.impl.FactorAgentContract.REVIEW;
import static com.mx.nqboard.factor.service.impl.FactorAgentStore.WAIT_FOR_BAR;

/**
 * @author SpicyRabbitLeg
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "factor.agent", name = "enabled", havingValue = "true")
class FactorAgentWorker {

	private final FactorAgentStore store;
	private final FactorIntradayStore intraday;
	private final FactorResearchStore clock;
	private final FactorDifyClient client;
	private final FactorAgentContract contract;

	@Scheduled(fixedDelayString = "${factor.agent.card-poll-millis:1500}", scheduler = "factorAgentScheduler")
	void pollCards() {
		run(PREPARE);
	}

	@Scheduled(fixedDelayString = "${factor.agent.signal-poll-millis:1000}", scheduler = "factorAgentScheduler")
	void pollSignals() {
		run(REVIEW);
	}

	@Scheduled(fixedDelayString = "${factor.agent.validation-poll-millis:750}", scheduler = "factorAgentScheduler")
	void verifySignals() {
		store.verifyNext(this::freshness);
	}

	private void run(String task) {
		FactorAgentJobEntity job = store.claim(task);
		if (job == null) {
			return;
		}
		var response = client.run(task, job.getRequest(), Duration.between(clock.now(), job.getDeadline()));
		LocalDateTime received = clock.now();
		String error = response.getError();
		JsonNode result = null;
		if (error == null) {
			try {
				result = contract.verify(task, contract.parse(job.getRequest()), contract.parse(response.getOutput()));
			}
			catch (FactorAgentContract.Rejection ex) {
				error = ex.getMessage();
			}
		}
		if (error != null) {
			log.warn("Dify factor job {} task {} returned {}", job.getId(), task, error);
		}
		store.capture(job, response, result, error, received);
	}

	private String freshness(RuleSignalEntity signal, ScenarioCardEntity card, LocalDateTime cutoff) {
		JsonNode trigger = intraday.json(signal.getDetail());
		JsonNode plan = intraday.json(card.getPlan());
		BigDecimal floor = trigger.path("pullbackLow").decimalValue();
		String benchmark = plan.path("benchmarkCode").asText();
		BigDecimal benchmarkClose = plan.path("benchmarkClose").isNumber() ? plan.path("benchmarkClose").decimalValue() : null;
		Map<String, BigDecimal> peers = new LinkedHashMap<>();
		plan.path("peers").forEach(peer -> peers.put(peer.path("code").asText(), peer.path("lastClose").decimalValue()));
		IntradayVwapRule.Plan rule = new IntradayVwapRule.Plan(signal.getTargetDate(), signal.getTriggerMinute(),
				signal.getStockCode(), peers, benchmark, benchmarkClose);
		Set<String> codes = new LinkedHashSet<>(peers.keySet());
		codes.add(signal.getStockCode());
		codes.add(benchmark);
		var expected = IntradayVwapRule.minutes(signal.getTargetDate(), cutoff).stream()
				.filter(minute -> minute.isAfter(signal.getTriggerMinute())).toList();
		if (expected.isEmpty()) {
			return null;
		}
		var bars = intraday.observations(expected.get(0), codes, cutoff);
		for (LocalDateTime minute : expected) {
			Map<String, IntradayVwapRule.Quote> values = bars.getOrDefault(minute, Map.of());
			IntradayVwapRule.Quote stock = values.get(signal.getStockCode());
			IntradayVwapRule.Strength strength = IntradayVwapRule.strength(rule, values);
			if (stock != null && stock.getVolume().signum() > 0 && stock.getLow().compareTo(floor) < 0) {
				return "PRICE_INVALIDATED";
			}
			if (strength.isUsable() && !strength.isStrong()) {
				return "PEERS_INVALIDATED";
			}
			if (stock == null || stock.getVolume().signum() == 0 || !strength.isUsable()) {
				return cutoff.isBefore(minute.plusSeconds(IntradayVwapRule.GRACE_SECONDS)) ? WAIT_FOR_BAR : "MARKET_DATA_GAP";
			}
		}
		return null;
	}

}
