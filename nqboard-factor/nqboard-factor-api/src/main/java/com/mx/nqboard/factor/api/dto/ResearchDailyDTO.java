package com.mx.nqboard.factor.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDate;

@Getter
@Setter
@Schema(description = "独立 Agent 日线查询")
public class ResearchDailyDTO {

	@Schema(description = "股票或指数的 Tushare 代码，例如 600000.SH 或 000001.SH")
	@Pattern(regexp = "[0-9]{6}\\.(SH|SZ|BJ)")
	@NotBlank
	private String symbol;

	@Schema(description = "起始日期（含），默认结束日前 6 个自然日")
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate startDate;

	@Schema(description = "结束日期（含），默认北京时间今天")
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate endDate;

	@Schema(description = "资产类型 STOCK 或 INDEX，默认 STOCK")
	@Pattern(regexp = "STOCK|INDEX")
	private String asset = "STOCK";

}
