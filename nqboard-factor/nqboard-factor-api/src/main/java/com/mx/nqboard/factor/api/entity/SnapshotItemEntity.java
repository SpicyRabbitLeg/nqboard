package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import lombok.Getter;
import lombok.Setter;

/**
 * 表名：factor_snapshot_item
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_snapshot_item")
public class SnapshotItemEntity extends BaseEntity {

	/**
	 * 快照数据集明细主键。
	 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/**
	 * 所属收盘快照 ID。
	 */
	private Long snapshotId;

	/**
	 * 该明细对应的数据集。
	 */
	private IngestDataset dataset;

	/**
	 * 该数据集在快照中固定使用的采集分片 ID。
	 */
	private Long sliceId;

}
