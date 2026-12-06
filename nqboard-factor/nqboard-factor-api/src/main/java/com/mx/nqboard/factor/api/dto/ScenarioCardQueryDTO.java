package com.mx.nqboard.factor.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@Schema(description = "次日剧本查询条件")
public class ScenarioCardQueryDTO extends IntradayQueryDTO {

	@Schema(description = "候选池运行 ID")
	@Positive
	private Long selectionRunId;

	@Schema(description = "申万主行业代码")
	@Size(max = 24)
	private String sectorCode;

}
