package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "目标交易日 T查询结果")
public class IntradayDayVO {

	@Schema(description = "目标交易日 T")
	LocalDate targetDate;
	@Schema(description = "当日任务和候选池状态")
	String status;
	@Schema(description = "数据状态更新时间")
	OffsetDateTime updatedAt;
	@Schema(description = "采集来源、覆盖状态与候选池引用")
	JsonNode feeds;

}
