package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.time.OffsetDateTime;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "Dify 剧本补充与盘中复核")
public class FactorAgentReviewVO {

	@Schema(description = "任务 ID")
	String jobId;
	@Schema(description = "待处理、执行中、待核对、确认、观察、否决、证据不足、失败或过期")
	String status;
	@Schema(description = "Dify 工作流运行 ID")
	String workflowRunId;
	@Schema(description = "Dify 响应到达时间")
	OffsetDateTime returnedAt;
	@Schema(description = "NQBoard 完成复核的时间")
	OffsetDateTime finishedAt;
	@Schema(description = "复核最晚有效时间")
	OffsetDateTime deadline;
	@Schema(description = "异常、超时或失效原因代码")
	String errorCode;
	@Schema(description = "审核结论、摘要、理由及引用 ID")
	JsonNode result;
	@Schema(description = "本次输出引用的已冻结证据")
	JsonNode references;
	@Schema(description = "工作流、模型和提示词的归档版本")
	JsonNode deployment;

}
