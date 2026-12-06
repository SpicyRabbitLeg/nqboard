package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

/**
 * 表名：factor_signal_stream
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_signal_stream")
public class SignalStreamEntity extends BaseEntity {

	/** 固定的事件流锁行主键。 */
	@TableId(type = IdType.INPUT)
	private Long id;

}
