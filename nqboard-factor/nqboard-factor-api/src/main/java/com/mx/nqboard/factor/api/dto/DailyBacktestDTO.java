package com.mx.nqboard.factor.api.dto;

import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * @author SpicyRabbitLeg
 */
@Data
@Schema(description = "申万一级行业组合回放请求")
public class DailyBacktestDTO {

	@NotNull
	@Schema(description = "选股日 D 的区间起点")
	private LocalDate startDate;

	@NotNull
	@Schema(description = "选股日 D 的区间终点")
	private LocalDate endDate;

	@NotNull
	@DecimalMin("1000")
	@DecimalMax("1000000000")
	@Digits(integer = 10, fraction = 2)
	@Schema(description = "每组模拟初始资金，单位元")
	private BigDecimal initialCash;

	@NotBlank
	@Size(max = 64)
	@Schema(description = "客户端幂等编号。同一次提交重试沿用原编号")
	private String requestId;

	@Schema(description = "选股策略版本，省略时使用首轮申万行业版")
	private String strategyVersion;

	@Size(min = 1, max = 5)
	@Schema(description = "实验组，省略时运行原有三个日频对照组")
	private List<@NotNull BacktestGroupEnum> groups;

	@DecimalMin("0.001")
	@DecimalMax("0.30")
	@Digits(integer = 1, fraction = 5)
	@Schema(description = "闭合分钟成交量参与率，默认 0.10")
	private BigDecimal participationRate;

	@DecimalMin("0")
	@DecimalMax("0.01")
	@Digits(integer = 1, fraction = 6)
	@Schema(description = "单边佣金率，默认 0.00025")
	private BigDecimal commissionRate;

	@DecimalMin("0")
	@DecimalMax("100")
	@Digits(integer = 3, fraction = 2)
	@Schema(description = "逐笔佣金最低额（元），默认 5")
	private BigDecimal minimumCommission;

	@DecimalMin("0")
	@DecimalMax("0.05")
	@Digits(integer = 1, fraction = 6)
	@Schema(description = "单边不利滑点率，默认 0.0005")
	private BigDecimal slippageRate;

	@Schema(description = "验证区间首日，和样本外首日一起填写，省略时按时间划分")
	private LocalDate validationStartDate;

	@Schema(description = "样本外区间首日，省略时按时间划分")
	private LocalDate outOfSampleStartDate;

	@Size(max = 48)
	@Schema(description = "重跑时沿用的冻结时间，ISO 8601，带时区")
	private String cutoffAt;

}
