package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 表名：factor_backtest_run
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_backtest_run")
public class BacktestRunEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/** 提交幂等键摘要。 */
	private String requestKey;

	/** 冻结的选股策略版本。 */
	private String strategyVersion;

	/** 冻结的成本模型版本。 */
	private String costModel;

	/** 回测选股日区间起点。 */
	private LocalDate startDate;

	/** 回测选股日区间终点。 */
	private LocalDate endDate;

	/** 各组初始模拟资金，单位元。 */
	private BigDecimal initialCash;

	/** 参与比较的实验组。 */
	private String experimentGroups;

	/** 回测运行状态。 */
	private String status;

	/** 执行尝试序号，与流水版本对应。 */
	private Integer attempt;

	/** 当前完成百分比。 */
	private Integer progress;

	/** 工作线程租约到期时间。 */
	private LocalDateTime leaseUntil;

	/** 数据冻结时刻，使用北京时间。 */
	private LocalDateTime cutoffAt;

	/** 净值、指标和覆盖报告。 */
	private String report;

	/** 任务异常或数据缺口原因。 */
	private String error;

}
