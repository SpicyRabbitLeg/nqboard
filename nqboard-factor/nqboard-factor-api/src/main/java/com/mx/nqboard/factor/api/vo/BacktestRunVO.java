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
@Schema(description = "申万一级行业组合回放任务")
public class BacktestRunVO {

	@Schema(description = "回测运行号")
	String id;

	@Schema(description = "策略版本")
	String strategyVersion;

	@Schema(description = "成本模型版本")
	String costModel;

	@Schema(description = "首个选股日")
	LocalDate startDate;

	@Schema(description = "最后一个选股日")
	LocalDate endDate;

	@Schema(description = "各组初始资金")
	BigDecimal initialCash;

	@Schema(description = "实验组")
	JsonNode groups;

	@Schema(description = "任务状态")
	String status;

	@Schema(description = "完成百分比")
	Integer progress;

	@Schema(description = "数据冻结时刻", type = "string", format = "date-time")
	String cutoffAt;

	@Schema(description = "净值与覆盖报告")
	JsonNode report;

	@Schema(description = "失败原因")
	String error;

}
