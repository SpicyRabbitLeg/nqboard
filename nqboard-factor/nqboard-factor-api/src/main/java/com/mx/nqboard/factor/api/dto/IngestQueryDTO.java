package com.mx.nqboard.factor.api.dto;

import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.enums.IngestStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@Schema(description = "因子采集批次分页查询条件")
public class IngestQueryDTO {

	@Schema(description = "交易日，筛选日期范围包含该交易日的批次", example = "2026-12-02")
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate tradeDate;

	@Schema(description = "批次提交时指定的数据集", example = "CLOSE")
	private IngestDataset dataset;

	@Schema(description = "采集批次当前状态", example = "WAITING_DATA")
	private IngestStatus status;

	@Schema(description = "批次级数据来源编码", example = "TUSHARE")
	private String source;

}
