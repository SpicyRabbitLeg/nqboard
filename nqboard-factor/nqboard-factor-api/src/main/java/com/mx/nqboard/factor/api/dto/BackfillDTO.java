package com.mx.nqboard.factor.api.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Value;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "因子历史数据补采请求")
public class BackfillDTO {

	@Schema(description = "要补采的数据集，CLOSE 表示按收盘流程采集", example = "DAILY")
	@NotNull
	IngestDataset dataset;

	@Schema(description = "补采开始日期，包含当天", example = "2026-12-02")
	@NotNull
	LocalDate startDate;

	@Schema(description = "补采结束日期，包含当天", example = "2026-12-03")
	@NotNull
	LocalDate endDate;

	@Schema(description = "补采原因，用于操作追溯", example = "补齐缺失日线")
	@NotBlank
	@Size(max = 200)
	String reason;

	@Schema(description = "客户端请求编号，用于防止重复提交。同一次请求重试时沿用原编号")
	@NotBlank
	@Size(max = 64)
	String requestId;

	@JsonCreator
	public BackfillDTO(@JsonProperty("dataset") IngestDataset dataset,
					   @JsonProperty("startDate") LocalDate startDate,
					   @JsonProperty("endDate") LocalDate endDate,
					   @JsonProperty("reason") String reason,
					   @JsonProperty("requestId") String requestId) {
		this.dataset = dataset;
		this.startDate = startDate;
		this.endDate = endDate;
		this.reason = reason;
		this.requestId = requestId;
	}

}
