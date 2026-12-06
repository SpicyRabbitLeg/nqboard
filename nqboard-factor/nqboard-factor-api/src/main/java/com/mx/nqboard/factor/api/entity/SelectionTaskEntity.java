package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/**
 * 表名：factor_selection_task
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_selection_task")
public class SelectionTaskEntity extends BaseEntity {

	/**
	 * 待执行选股任务主键。
	 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/**
	 * 选股任务使用的收盘快照 ID。
	 */
	private Long snapshotId;

	/**
	 * 该选股任务面向的目标交易日。
	 */
	private LocalDate targetDate;

	/**
	 * 选股任务状态，与快照一起创建时为 PENDING。
	 */
	private String status;

}
