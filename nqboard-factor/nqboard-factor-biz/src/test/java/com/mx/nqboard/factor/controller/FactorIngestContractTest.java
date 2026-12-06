package com.mx.nqboard.factor.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.factor.api.dto.BackfillDTO;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.enums.IngestStatus;
import com.mx.nqboard.factor.api.vo.IngestBatchVO;
import com.mx.nqboard.factor.api.vo.IngestGapVO;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author SpicyRabbitLeg
 */
class FactorIngestContractTest {

	private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	@Test
	void readsTheExistingBackfillPayloadAndValidatesRequiredFields() throws Exception {
		BackfillDTO request = mapper.readValue("""
				{"dataset":"DAILY","startDate":"2026-12-02","endDate":"2026-12-03","reason":"fixture","requestId":"job-17"}
				""", BackfillDTO.class);
		assertThat(request).isEqualTo(new BackfillDTO(IngestDataset.DAILY, LocalDate.of(2026, 12, 2),
				LocalDate.of(2026, 12, 3), "fixture", "job-17"));
		BackfillDTO invalid = mapper.readValue("{\"reason\":\" \"}", BackfillDTO.class);
		try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
			assertThat(factory.getValidator().validate(request)).isEmpty();
			assertThat(factory.getValidator().validate(invalid))
					.extracting(violation -> violation.getPropertyPath().toString())
					.containsExactlyInAnyOrder("dataset", "startDate", "endDate", "reason", "requestId");
		}
	}

	@Test
	void preservesTheBatchGapAndFeignResponseFields() throws Exception {
		String id = "9007199254740993";
		LocalDate date = LocalDate.of(2026, 12, 2);
		OffsetDateTime capturedAt = OffsetDateTime.parse("2026-12-02T21:08:00+08:00");
		IngestBatchVO.SliceVO slice = new IngestBatchVO.SliceVO("18", date, IngestDataset.DAILY, "TUSHARE", "COMPLETE",
				1, 1, 0, 0, capturedAt, null);
		IngestBatchVO batch = new IngestBatchVO(id, IngestDataset.CLOSE, "TUSHARE", date, date, IngestStatus.READY, 1,
				1, 0, 0, "91", capturedAt, null, List.of(slice));
		var batchJson = mapper.readTree(mapper.writeValueAsString(batch));
		assertThat(batchJson.path("id").asText()).isEqualTo(id);
		assertThat(batchJson.path("status").asText()).isEqualTo("READY");
		assertThat(batchJson.path("snapshotId").asText()).isEqualTo("91");
		assertThat(batchJson.at("/slices/0/availableAt").asText()).isEqualTo("2026-12-02T21:08:00+08:00");
		assertThat(batchJson.at("/slices/0/receivedCount").asInt()).isOne();
		assertThat(batchJson.at("/slices/0/error").isNull()).isTrue();

		IngestGapVO gap = new IngestGapVO("19", date, IngestDataset.DAILY, "600000.SH", "EXPECTED_SECURITY_MISSING");
		assertThat(mapper.writeValueAsString(gap)).contains("\"businessKey\":\"600000.SH\"");
		assertThat(mapper.readValue(mapper.writeValueAsString(gap), IngestGapVO.class)).isEqualTo(gap);

		R<RunIdVO> submitted = mapper.readValue("{\"code\":0,\"data\":{\"runId\":\"" + id + "\"}}",
				new TypeReference<R<RunIdVO>>() {});
		assertThat(submitted.getData().getRunId()).isEqualTo(id);
		assertThat(mapper.writeValueAsString(submitted.getData())).isEqualTo("{\"runId\":\"" + id + "\"}");
	}

}
