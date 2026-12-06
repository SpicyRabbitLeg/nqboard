package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.util.List;

@Value
@Schema(description = "独立研究 Agent 查询工具返回")
public class ResearchQueryVO {

	@Schema(description = "OK、PARTIAL、NO_DATA、SOURCE_ERROR 或 INVALID_RANGE")
	String status;
	@Schema(description = "实际返回的数据来源")
	String source;
	@Schema(description = "查询完成时刻，包含北京时间偏移", type = "string", format = "date-time")
	String queriedAt;
	@Schema(description = "可引用的行情、选股或公告条目")
	List<JsonNode> items;
	@Schema(description = "结果是否因本次查询数量上限而截断")
	boolean truncated;
	@Schema(description = "来源异常、可见范围调整或覆盖说明")
	String reason;

}
