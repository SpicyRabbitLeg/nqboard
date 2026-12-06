package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static com.mx.nqboard.factor.service.impl.FactorAgentContract.REVIEW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * @author SpicyRabbitLeg
 */
class FactorAgentContractTest {

	private final ObjectMapper json = new ObjectMapper();
	private final FactorAgentContract contract = new FactorAgentContract(json);

	@Test
	void rejectsWrongIdentityOrMissingSupportForConfirmation() {
		ObjectNode request = request();
		ObjectNode result = output(request, "CONFIRM");
		result.put("event_id", "other");
		assertThatThrownBy(() -> contract.verify(REVIEW, request, result)).hasMessage("IDENTITY_MISMATCH");

		result.put("event_id", "notice");
		result.withArray("evidence_ids").removeAll();
		assertThatThrownBy(() -> contract.verify(REVIEW, request, result)).hasMessage("UNSUPPORTED_CONFIRM");
	}

	@Test
	void acceptsNonConfirmingDecisionsAndRejectsUnexpectedFields() {
		ObjectNode request = request();
		for (String decision : java.util.List.of("WATCH", "VETO", "INSUFFICIENT")) {
			ObjectNode result = output(request, decision);
			assertThat(contract.verify(REVIEW, request, result)).isEqualTo(result);
			result.put("reference_price", 100);
			assertThatThrownBy(() -> contract.verify(REVIEW, request, result)).hasMessage("SCHEMA_MISMATCH");
		}
	}

	@Test
	void rejectsAmbiguousOrTrailingJson() {
		assertThatThrownBy(() -> contract.parse("{\"event_id\":\"1\",\"event_id\":\"2\"}"))
				.hasMessage("MALFORMED_JSON");
		assertThatThrownBy(() -> contract.parse("{} {}")).hasMessage("MALFORMED_JSON");
	}

	private ObjectNode request() {
		ObjectNode request = json.createObjectNode().put("schema_version", 1).put("task", REVIEW)
				.put("event_id", "notice").put("card_id", "41").put("card_version", 2).put("snapshot_id", "snap");
		request.putArray("evidence").addObject().put("id", "bar:1");
		return request;
	}

	private ObjectNode output(ObjectNode request, String decision) {
		ObjectNode output = request.deepCopy();
		output.remove("evidence");
		output.put("decision", decision).put("reason", "测试依据").put("invalidation", "测试条件");
		output.putArray("evidence_ids").add("bar:1");
		output.putArray("counter_evidence_ids");
		return output;
	}

}
