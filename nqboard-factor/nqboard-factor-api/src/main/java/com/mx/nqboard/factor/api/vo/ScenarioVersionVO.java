package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;
import java.time.OffsetDateTime;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "归档版本查询结果")
public class ScenarioVersionVO {

	@Schema(description = "归档版本号")
	Integer version;
	@Schema(description = "生成或变更阶段")
	String stage;
	@Schema(description = "本版剧本状态")
	String status;
	@Schema(description = "本版数据可见截止时间")
	OffsetDateTime cutoff;
	@Schema(description = "公告、竞价及状态原因")
	JsonNode evidence;
	@Schema(description = "绑定本版的 Dify 盘前消息分析")
	FactorAgentReviewVO agent;

}
