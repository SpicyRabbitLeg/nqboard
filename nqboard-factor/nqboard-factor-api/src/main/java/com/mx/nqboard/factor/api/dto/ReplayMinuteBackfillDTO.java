package com.mx.nqboard.factor.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.time.LocalDate;

@Data
@Schema(description = "单证券单日历史一分钟行情归档请求")
public class ReplayMinuteBackfillDTO {

	@NotNull
	@Schema(description = "已结束的交易日")
	private LocalDate tradeDate;

	@NotBlank
	@Pattern(regexp = "[0-9]{6}\\.(SH|SZ)")
	@Schema(description = "沪深证券或交易所指数代码")
	private String stockCode;

	@NotBlank
	@Pattern(regexp = "STOCK|INDEX")
	@Schema(description = "资产类型 STOCK 或 INDEX")
	private String asset;

}
