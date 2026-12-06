package com.mx.nqboard.factor.api.vo;

import java.time.LocalDate;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "选股运行摘要")
public class SelectionRunVO {

	@Schema(description = "选股运行 ID")
	String id;

	@Schema(description = "数据快照 ID")
	String snapshotId;

	@Schema(description = "策略版本")
	String strategyVersion;

	@Schema(description = "选股日 D")
	LocalDate tradeDate;

	@Schema(description = "目标交易日 T")
	LocalDate targetDate;

	@Schema(description = "选股运行状态")
	String status;

	@Schema(description = "市场闸门状态")
	String gateStatus;

	@Schema(description = "入选股票数")
	Integer selectedCount;

	@Schema(description = "市场指标、参数和覆盖说明")
	JsonNode detail;

	@Schema(description = "待补采或有效空池原因")
	String reason;

}
