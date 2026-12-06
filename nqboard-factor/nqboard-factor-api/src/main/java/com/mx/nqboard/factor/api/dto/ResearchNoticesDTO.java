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
@Schema(description = "独立 Agent 本地公告查询")
public class ResearchNoticesDTO {

	@Schema(description = "股票或指数的 Tushare 代码，例如 600000.SH 或 000001.SH")
	@Pattern(regexp = "[0-9]{6}\\.(SH|SZ|BJ)")
	@NotBlank
	private String symbol;

	@Schema(description = "公告日期下界（含），默认结束日前 6 个自然日")
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate startDate;

	@Schema(description = "公告日期上界（含），默认北京时间今天")
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate endDate;

}
