package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.config.FactorAgentProperties;
import com.mx.nqboard.factor.utils.FactorHash;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

/**
 * @author SpicyRabbitLeg
 */
@Component
@RequiredArgsConstructor
class FactorAgentContract {

	static final String PREPARE = "prepare_card";
	static final String REVIEW = "review_signal";
	private static final int SCHEMA = 1;
	private static final int MAX_NOTICES = 30;
	private static final int MAX_MINUTES = 30;
	private static final Set<String> DECISIONS = Set.of("CONFIRM", "WATCH", "VETO", "INSUFFICIENT");
	private static final Set<String> BASE_FIELDS = Set.of("schema_version", "task", "snapshot_id", "card_version",
			"evidence_ids", "counter_evidence_ids");

	private final ObjectMapper mapper;

	JsonNode deployment(FactorAgentProperties properties) {
		return mapper.createObjectNode().put("workflowVersion", properties.getWorkflowVersion())
				.put("promptVersion", properties.getPromptVersion()).put("modelId", properties.getModelId())
				.put("temperature", properties.getTemperature()).put("workflowId", properties.getExpectedWorkflowId())
				.put("requestTimeoutSeconds", properties.getRequestTimeoutSeconds())
				.put("reviewTtlSeconds", properties.getReviewTtlSeconds()).put("maxAttempts", properties.getMaxAttempts())
				.put("endpointHash", FactorHash.sha256(String.valueOf(properties.getBaseUrl())));
	}

	ObjectNode prepare(ScenarioCardEntity card, LocalDateTime cutoff, JsonNode detail) {
		ObjectNode plan = parse(card.getPlan()).deepCopy();
		ObjectNode payload = base(PREPARE, card.getId(), card.getActiveVersion(), card.getStockCode(), cutoff,
				card.getSnapshotId().toString());
		payload.put("selection_date", card.getSelectionDate().toString()).put("target_date", card.getTargetDate().toString())
				.put("sector_code", card.getSectorCode()).put("announcement_source", detail.path("announcementSource").asText());
		ArrayNode evidence = payload.putArray("evidence");
		addSelection(evidence, plan);
		addNotices(evidence, detail, cutoff);
		return payload;
	}

	ObjectNode review(RuleSignalEntity signal, JsonNode detail, LocalDateTime deadline) {
		JsonNode plan = detail.path("plan");
		JsonNode strength = detail.path("strength");
		ObjectNode payload = base(REVIEW, signal.getCardId(), signal.getCardVersion(), signal.getStockCode(),
				signal.getReceivedAt(), FactorHash.sha256(signal.getId() + "|" + signal.getTriggerMinute() + "|" + detail));
		payload.put("event_id", signal.getId().toString()).put("pattern", signal.getPattern())
				.put("trigger_minute", signal.getTriggerMinute().toString()).put("valid_until", deadline.toString())
				.put("reference_price", signal.getReferencePrice()).set("pullback_low", detail.path("pullbackLow"));
		ArrayNode evidence = payload.putArray("evidence");
		addSelection(evidence, plan);
		addNotices(evidence, detail, signal.getReceivedAt());
		JsonNode points = detail.path("minutes");
		for (int i = Math.max(0, points.size() - MAX_MINUTES); i < points.size(); i++) {
			JsonNode point = points.get(i);
			String id = point.path("barId").asText();
			if (!id.isBlank()) {
				evidence.addObject().put("id", "minute:" + id).put("type", "candidate_minute").set("data", point);
			}
		}
		strength.path("barIds").fields().forEachRemaining(entry -> evidence.addObject()
				.put("id", "peer:" + entry.getValue().asText()).put("type", "peer_return").put("symbol", entry.getKey())
				.set("data", strength.path("peerReturns").path(entry.getKey())));
		String benchmark = strength.path("benchmarkBarId").asText("");
		if (!benchmark.isBlank()) {
			evidence.addObject().put("id", "benchmark:" + benchmark).put("type", "benchmark_return")
					.put("symbol", plan.path("benchmarkCode").asText()).set("data", strength.path("benchmark"));
		}
		ObjectNode summary = strength.deepCopy();
		summary.remove(Set.of("barIds", "benchmarkBarId", "peerReturns"));
		payload.set("strength", summary);
		return payload;
	}

	JsonNode verify(String task, JsonNode request, JsonNode input) {
		if (!input.isObject() || !input.path("schema_version").isIntegralNumber()
				|| !input.path("schema_version").canConvertToInt() || input.path("schema_version").intValue() != SCHEMA) {
			throw new Rejection("SCHEMA_MISMATCH");
		}
		if (!input.path("task").equals(request.path("task")) || !input.path("snapshot_id").equals(request.path("snapshot_id"))
				|| !input.path("card_version").equals(request.path("card_version"))
				|| !input.path("card_id").equals(request.path("card_id"))
				|| REVIEW.equals(task) && !input.path("event_id").equals(request.path("event_id"))) {
			throw new Rejection("IDENTITY_MISMATCH");
		}
		Set<String> allowed = new HashSet<>(BASE_FIELDS);
		allowed.add("card_id");
		if (REVIEW.equals(task)) {
			allowed.addAll(Set.of("event_id", "decision", "reason", "invalidation"));
			String decision = requiredText(input.path("decision"), 30);
			if (!DECISIONS.contains(decision)) {
				throw new Rejection("SCHEMA_MISMATCH");
			}
			requiredText(input.path("reason"), 1200);
			requiredText(input.path("invalidation"), 600);
			if ("CONFIRM".equals(decision) && input.path("evidence_ids").isEmpty()) {
				throw new Rejection("UNSUPPORTED_CONFIRM");
			}
		}
		else {
			allowed.addAll(Set.of("summary", "claims", "counterclaims"));
			requiredText(input.path("summary"), 1200);
			strings(input.path("claims"), 10, 400);
			strings(input.path("counterclaims"), 10, 400);
			if ((!input.path("claims").isEmpty() || !input.path("counterclaims").isEmpty())
					&& input.path("evidence_ids").isEmpty() && input.path("counter_evidence_ids").isEmpty()) {
				throw new Rejection("EVIDENCE_OUT_OF_SCOPE");
			}
		}
		input.fieldNames().forEachRemaining(field -> {
			if (!allowed.contains(field)) {
				throw new Rejection("SCHEMA_MISMATCH");
			}
		});
		Set<String> sources = new HashSet<>();
		request.path("evidence").forEach(item -> sources.add(item.path("id").asText()));
		Set<String> references = strings(input.path("evidence_ids"), 25, 100);
		Set<String> counter = strings(input.path("counter_evidence_ids"), 25, 100);
		if (!sources.containsAll(references) || !sources.containsAll(counter)) {
			throw new Rejection("EVIDENCE_OUT_OF_SCOPE");
		}
		return input;
	}

	ArrayNode references(JsonNode request, JsonNode result) {
		Set<String> used = new HashSet<>();
		result.path("evidence_ids").forEach(node -> used.add(node.asText()));
		result.path("counter_evidence_ids").forEach(node -> used.add(node.asText()));
		ArrayNode references = mapper.createArrayNode();
		request.path("evidence").forEach(node -> {
			if (used.contains(node.path("id").asText())) {
				references.add(node);
			}
		});
		return references;
	}

	JsonNode parse(String json) {
		try {
			return mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
					DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(json);
		}
		catch (JsonProcessingException ex) {
			throw new Rejection("MALFORMED_JSON");
		}
	}

	String archive(String output) {
		if (output == null) {
			return null;
		}
		return mapper.createObjectNode().put("output", output).toString();
	}

	private ObjectNode base(String task, long cardId, int version, String code, LocalDateTime cutoff, String snapshotId) {
		return mapper.createObjectNode().put("schema_version", SCHEMA).put("task", task).put("card_id", Long.toString(cardId))
				.put("card_version", version).put("stock_code", code).put("as_of", cutoff.toString())
				.put("time_zone", "Asia/Shanghai").put("snapshot_id", snapshotId);
	}

	private void addSelection(ArrayNode evidence, JsonNode plan) {
		String id = plan.path("rankItemId").asText("");
		if (!id.isBlank()) {
			evidence.addObject().put("id", "rank:" + id).put("type", "selection_factors")
					.set("data", plan.path("selectionFactors"));
		}
	}

	private void addNotices(ArrayNode evidence, JsonNode detail, LocalDateTime cutoff) {
		int count = 0;
		for (JsonNode notice : detail.path("announcements")) {
			if (count == MAX_NOTICES) {
				break;
			}
			String id = notice.path("id").asText("");
			if (!id.isBlank() && visible(notice, "availableAt", cutoff, false) && visible(notice, "eventAt", cutoff, true)) {
				evidence.addObject().put("id", "notice:" + id).put("type", "announcement").set("data", notice);
				count++;
			}
		}
	}

	private static boolean visible(JsonNode notice, String field, LocalDateTime cutoff, boolean optional) {
		return !notice.hasNonNull(field) ? optional : !LocalDateTime.parse(notice.path(field).asText()).isAfter(cutoff);
	}

	private static String requiredText(JsonNode field, int max) {
		if (!field.isTextual() || field.textValue().isBlank() || field.textValue().length() > max) {
			throw new Rejection("SCHEMA_MISMATCH");
		}
		return field.textValue();
	}

	private static Set<String> strings(JsonNode field, int count, int length) {
		if (!field.isArray() || field.size() > count) {
			throw new Rejection("SCHEMA_MISMATCH");
		}
		Set<String> values = new HashSet<>();
		field.forEach(item -> values.add(requiredText(item, length)));
		return values;
	}

	static class Rejection extends RuntimeException {

		Rejection(String code) {
			super(code);
		}

	}

}
