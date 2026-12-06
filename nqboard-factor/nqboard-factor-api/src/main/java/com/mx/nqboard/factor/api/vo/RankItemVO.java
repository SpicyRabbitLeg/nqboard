package com.mx.nqboard.factor.api.vo;

import java.math.BigDecimal;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "行业或股票排名")
public class RankItemVO {

	@Schema(description = "排名记录 ID")
	String id;

	@Schema(description = "对象类型，SECTOR 或 STOCK")
	String kind;

	@Schema(description = "行业或股票代码")
	String objectCode;

	@Schema(description = "主行业代码")
	String sectorCode;

	@Schema(description = "入选状态")
	String selectionStatus;

	@Schema(description = "排序号")
	Integer rankNo;

	@Schema(description = "总分")
	BigDecimal score;

	@Schema(description = "因子原值、分位数及原因")
	JsonNode detail;

}
