package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 表名：factor_ingest_slice
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_ingest_slice")
public class IngestSliceEntity extends BaseEntity {

	/**
	 * 采集分片主键。
	 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/**
	 * 所属采集批次 ID。
	 */
	private Long batchId;

	/**
	 * 复用已有数据时指向实际存储记录的原分片 ID，自采分片为空。
	 */
	private Long recordSliceId;

	/**
	 * 创建该分片时的批次执行次数。
	 */
	private Integer attempt;

	/**
	 * 分片所属的交易日。
	 */
	private LocalDate tradeDate;

	/**
	 * 分片采集的数据集。
	 */
	private IngestDataset dataset;

	/**
	 * 实际使用的数据来源编码。
	 */
	private String source;

	/**
	 * 覆盖状态。COMPLETE 表示完整，RECONSTRUCTED 表示历史重建，PARTIAL 表示存在缺口。
	 */
	private String coverage;

	/**
	 * 该分片应到的记录数。
	 */
	private Integer expectedCount;

	/**
	 * 该分片实到的记录数。
	 */
	private Integer receivedCount;

	/**
	 * 该分片中已按停牌核销的记录数。
	 */
	private Integer suspendedCount;

	/**
	 * 该分片记录的缺口数量。
	 */
	private Integer gapCount;

	/**
	 * 分片数据校验后可读取的时间，使用北京时间。
	 */
	private LocalDateTime availableAt;

	/**
	 * 分片级异常或数据来源提示。
	 */
	private String error;

}
