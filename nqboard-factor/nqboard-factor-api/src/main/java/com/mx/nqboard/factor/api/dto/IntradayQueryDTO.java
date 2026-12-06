package com.mx.nqboard.factor.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@Schema(description = "盘中剧本及事件查询条件")
public class IntradayQueryDTO {

	@Schema(description = "目标交易日 T")
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate targetDate;

	@Schema(description = "证券代码，例如 600000.SH")
	@Size(max = 24)
	private String stockCode;

	@Schema(description = "剧本或规则事件状态")
	@Size(max = 36)
	private String status;

}
