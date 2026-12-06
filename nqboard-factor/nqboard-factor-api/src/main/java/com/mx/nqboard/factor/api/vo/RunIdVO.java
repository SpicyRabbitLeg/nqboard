package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "因子任务提交结果")
public class RunIdVO {

	@Schema(description = "采集批次运行号，用于查询任务进度", example = "17")
	String runId;

	@JsonCreator
	public RunIdVO(@JsonProperty("runId") String runId) {
		this.runId = runId;
	}

}
