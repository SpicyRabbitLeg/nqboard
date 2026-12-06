package com.mx.nqboard.factor.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDate;
import java.time.LocalTime;

@Getter
@Setter
@Schema(description = "独立 Agent 闭合分钟线查询")
public class ResearchMinutesDTO {

	@Schema(description = "股票或指数的 Tushare 代码，例如 600000.SH 或 000001.SH")
	@Pattern(regexp = "[0-9]{6}\\.(SH|SZ|BJ)")
	@NotBlank
	private String symbol;

	@Schema(description = "交易日，默认北京时间今天")
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate tradeDate;

	@Schema(description = "资产类型 STOCK 或 INDEX，默认 STOCK")
	@Pattern(regexp = "STOCK|INDEX")
	private String asset = "STOCK";

	@Schema(description = "起始闭合分钟")
	@NotNull
	@DateTimeFormat(iso = DateTimeFormat.ISO.TIME)
	private LocalTime from = LocalTime.of(9, 31);

	@Schema(description = "结束闭合分钟")
	@NotNull
	@DateTimeFormat(iso = DateTimeFormat.ISO.TIME)
	private LocalTime to = LocalTime.of(15, 0);

	@Schema(description = "返回最近的分钟数，默认 60，最大 120")
	@NotNull
	@Min(1)
	@Max(120)
	private Integer limit = 60;

}
