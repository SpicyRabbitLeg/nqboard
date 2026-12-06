package com.mx.nqboard.factor.api.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;
import java.time.OffsetDateTime;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "此变更的服务端持久化游标查询结果")
public class SignalChangeVO {

	@Schema(description = "此变更的服务端持久化游标")
	String cursor;
	@Schema(description = "变更类型")
	String changeType;
	@Schema(description = "发生变更时的事件状态")
	String status;
	@Schema(description = "变更发生时间")
	OffsetDateTime changedAt;
	@Schema(description = "事件摘要")
	RuleSignalVO signal;

}
