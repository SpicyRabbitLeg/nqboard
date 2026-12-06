package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/**
 * 表名：factor_ingest_gap
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_ingest_gap")
public class IngestGapEntity extends BaseEntity {

	/**
	 * 采集缺口记录主键。
	 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/**
	 * 所属采集批次 ID。
	 */
	private Long batchId;

	/**
	 * 产生该缺口的采集分片 ID。
	 */
	private Long sliceId;

	/**
	 * 缺口所属的交易日。
	 */
	private LocalDate tradeDate;

	/**
	 * 出现缺口的数据集。
	 */
	private IngestDataset dataset;

	/**
	 * 出现缺口的证券代码或数据集业务键。
	 */
	private String businessKey;

	/**
	 * 缺口原因编码，用于区分漏采、来源异常和校验失败等情况。
	 */
	private String reason;

}
