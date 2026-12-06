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
 * 表名：factor_snapshot
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_snapshot")
public class SnapshotEntity extends BaseEntity {

	/**
	 * 收盘快照主键。
	 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/**
	 * 发布该快照的采集批次 ID。
	 */
	private Long batchId;

	/**
	 * 快照覆盖的收盘交易日。
	 */
	private LocalDate tradeDate;

	/**
	 * 快照对应的目标交易日，为收盘交易日的下一交易日。
	 */
	private LocalDate targetDate;

	/**
	 * 快照发布后可读取的时间，使用北京时间。
	 */
	private LocalDateTime availableAt;

	/**
	 * 快照清单 JSON，记录数据集与采集分片的对应关系及重建口径。
	 */
	private String manifest;

}
