package com.mx.nqboard.factor.api.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

@Value
@Schema(description = "历史分钟归档结果")
public class ReplayMinuteBackfillVO {

	@Schema(description = "供应商接口")
	String source;

	@Schema(description = "已接收的有效历史分钟数，重复归档会复用同版本")
	int received;

	@Schema(description = "处理状态或供应商异常原因")
	String status;

}
