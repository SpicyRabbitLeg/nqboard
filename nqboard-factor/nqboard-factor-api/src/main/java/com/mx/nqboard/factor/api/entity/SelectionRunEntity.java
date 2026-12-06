package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/**
 * 表名：factor_selection_run
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_selection_run")
public class SelectionRunEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/** 收盘快照 ID。 */
	private Long snapshotId;

	/** 冻结的策略版本。 */
	private String strategyVersion;

	/** 收盘选股日 D。 */
	private LocalDate tradeDate;

	/** 计划买入日 T。 */
	private LocalDate targetDate;

	/** 选股运行状态。 */
	private String status;

	/** 市场闸门状态。 */
	private String gateStatus;

	/** 实际入选股票数。 */
	private Integer selectedCount;

	/** 市场因子、参数及覆盖数据。 */
	private String detail;

	/** 未就绪或有效空池的原因。 */
	private String reason;

}
