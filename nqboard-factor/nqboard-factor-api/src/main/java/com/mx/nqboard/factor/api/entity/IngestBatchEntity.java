package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.enums.IngestStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 表名：factor_ingest_batch
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_ingest_batch")
public class IngestBatchEntity extends BaseEntity {

	/**
	 * 采集批次主键。
	 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/**
	 * 批次提交幂等键的 SHA-256 摘要。
	 */
	private String requestKey;

	/**
	 * 提交方标识，人工补采记录用户 ID，定时采集记录 quartz。
	 */
	private String caller;

	/**
	 * 批次提交时指定的数据集，CLOSE 表示按收盘流程采集。
	 */
	private IngestDataset dataset;

	/**
	 * 批次覆盖的开始日期，包含当天。
	 */
	private LocalDate startDate;

	/**
	 * 批次覆盖的结束日期，包含当天。
	 */
	private LocalDate endDate;

	/**
	 * 采集触发说明或人工补采原因。
	 */
	private String reason;

	/**
	 * 批次当前的采集及处理状态。
	 */
	private IngestStatus status;

	/**
	 * 批次被领取执行的累计次数，创建时为 0。
	 */
	private Integer attempt;

	/**
	 * 当前工作线程的租约到期时间，使用北京时间。
	 */
	private LocalDateTime leaseUntil;

	/**
	 * 允许再次自动领取的时间，使用北京时间。为空时没有计划中的自动重试。
	 */
	private LocalDateTime retryAt;

	/**
	 * 该批次关联的最近一个收盘快照 ID，未发布时为空。
	 */
	private Long snapshotId;

	/**
	 * 批次所用分片的应到记录数之和。
	 */
	private Integer expectedCount;

	/**
	 * 批次所用分片的实到记录数之和。
	 */
	private Integer receivedCount;

	/**
	 * 批次所用分片中已按停牌核销的记录数之和。
	 */
	private Integer suspendedCount;

	/**
	 * 批次所用分片的缺口记录数之和。
	 */
	private Integer gapCount;

	/**
	 * 批次级异常或缺口摘要。
	 */
	private String error;

	/**
	 * 逻辑删除标记，0 表示正常，1 表示已删除。
	 */
	@TableLogic
	@TableField(fill = FieldFill.INSERT)
	private String delFlag = "0";

}
