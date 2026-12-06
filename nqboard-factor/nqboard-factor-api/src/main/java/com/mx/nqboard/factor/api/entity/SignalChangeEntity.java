package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 表名：factor_signal_change
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_signal_change")
public class SignalChangeEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/** 规则事件 ID。 */
	private Long signalId;

	/** 持久化变更时间。 */
	private LocalDateTime changedAt;

	/** 变更类型。 */
	private String changeType;

	/** 变更发生时的事件状态。 */
	private String status;

}
