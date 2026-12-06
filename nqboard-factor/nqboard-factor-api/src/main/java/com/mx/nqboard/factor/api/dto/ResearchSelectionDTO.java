package com.mx.nqboard.factor.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;
import jakarta.validation.constraints.Pattern;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDate;

@Getter
@Setter
@Schema(description = "独立 Agent 选股和行业查询")
public class ResearchSelectionDTO {

	@Schema(description = "已发布的选股日 D，默认最近一次已发布选股")
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate decisionDate;

	@Schema(description = "股票或指数的 Tushare 代码，例如 600000.SH 或 000001.SH")
	@Pattern(regexp = "[0-9]{6}\\.(SH|SZ|BJ)")
	private String symbol;

	@Schema(description = "可选申万主行业代码，例如 801780.SI")
	@Pattern(regexp = "[0-9]{6}\\.SI")
	private String sector;

}
