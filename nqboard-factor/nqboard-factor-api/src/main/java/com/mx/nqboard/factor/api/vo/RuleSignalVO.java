package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "规则事件查询结果")
public class RuleSignalVO {

	@Schema(description = "规则事件 ID")
	String signalId;
	@Schema(description = "关联剧本 ID")
	String cardId;
	@Schema(description = "规则触发时的剧本版本")
	Integer cardVersion;
	@Schema(description = "选股日 D")
	LocalDate selectionDate;
	@Schema(description = "目标交易日 T")
	LocalDate targetDate;
	@Schema(description = "证券代码")
	String stockCode;
	@Schema(description = "规则形态版本")
	String pattern;
	@Schema(description = "规则事件状态")
	String status;
	@Schema(description = "触发评估的闭合分钟")
	OffsetDateTime triggerMinute;
	@Schema(description = "首次记录规则事件的时间")
	OffsetDateTime receivedAt;
	@Schema(description = "触发规则参考价，元")
	BigDecimal referencePrice;
	@Schema(description = "冻结的来源、同行及截至触发分钟的行情")
	JsonNode evidence;
	@Schema(description = "后续失效原因与可见时间")
	JsonNode invalidation;
	@Schema(description = "Dify 盘中复核状态、返回时间及引用证据")
	FactorAgentReviewVO agent;

}
