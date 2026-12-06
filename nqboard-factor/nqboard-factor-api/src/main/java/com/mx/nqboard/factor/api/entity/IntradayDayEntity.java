package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 表名：factor_intraday_day
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_intraday_day")
public class IntradayDayEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;
	/** 目标交易日。 */
	private LocalDate targetDate;
	/** 盘中任务与候选池状态。 */
	private String status;
	/** 采集实例的租约标识。 */
	private String leaseToken;
	/** 租约到期时间。 */
	private LocalDateTime leaseUntil;
	/** 最近采集状态更新时间。 */
	private LocalDateTime updatedAt;
	/** 公告、竞价、分钟源状态和最近缺口。 */
	private String detail;

}
