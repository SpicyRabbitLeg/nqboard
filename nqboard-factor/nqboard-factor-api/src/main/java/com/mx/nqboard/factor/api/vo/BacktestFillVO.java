package com.mx.nqboard.factor.api.vo;

import java.time.LocalDate;
import java.math.BigDecimal;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "模拟成交或拒单流水")
public class BacktestFillVO {

	@Schema(description = "流水 ID")
	String id;

	@Schema(description = "实验组")
	String runGroup;

	@Schema(description = "证券代码")
	String stockCode;

	@Schema(description = "选股日 D")
	LocalDate signalDate;

	@Schema(description = "尝试成交日")
	LocalDate tradeDate;

	@Schema(description = "买卖方向")
	String side;

	@Schema(description = "未成原因，空表示成交")
	String reason;

	@Schema(description = "成交股数")
	Long quantity;

	@Schema(description = "成交价格")
	BigDecimal price;

	@Schema(description = "交易费用")
	BigDecimal fee;

	@Schema(description = "等价权益调整金额")
	BigDecimal adjustment;

	@Schema(description = "选股快照 ID")
	String snapshotId;

	@Schema(description = "日线来源记录 ID")
	String barRecordId;

	@Schema(description = "分钟成交时刻、规则事件、Agent 归档和持仓权益变动")
	JsonNode trace;

}
