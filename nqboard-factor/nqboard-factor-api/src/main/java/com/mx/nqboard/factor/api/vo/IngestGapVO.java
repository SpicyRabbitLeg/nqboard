package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "因子数据采集缺口")
public class IngestGapVO {

	@Schema(description = "缺口记录 ID")
	String id;

	@Schema(description = "缺口所属的交易日")
	LocalDate tradeDate;

	@Schema(description = "发生缺口的数据集")
	IngestDataset dataset;

	@Schema(description = "出现缺口的证券代码或数据集业务键", example = "600000.SH")
	String businessKey;

	@Schema(description = "缺口原因编码", example = "EXPECTED_SECURITY_MISSING")
	String reason;

	@JsonCreator
	public IngestGapVO(@JsonProperty("id") String id,
					   @JsonProperty("tradeDate") LocalDate tradeDate,
					   @JsonProperty("dataset") IngestDataset dataset,
					   @JsonProperty("businessKey") String businessKey,
					   @JsonProperty("reason") String reason) {
		this.id = id;
		this.tradeDate = tradeDate;
		this.dataset = dataset;
		this.businessKey = businessKey;
		this.reason = reason;
	}

}
