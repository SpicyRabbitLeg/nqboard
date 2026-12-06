package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 表名：factor_source_record
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_source_record")
public class SourceRecordEntity extends BaseEntity {

	/**
	 * 来源数据记录主键。
	 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/**
	 * 实际保存该来源记录的采集分片 ID。
	 */
	private Long sliceId;

	/**
	 * 分片内标识该记录的业务键，例如证券代码或公告哈希。
	 */
	private String businessKey;

	/**
	 * 原始记录 JSON 的 SHA-256 摘要，用于识别来源内容变化。
	 */
	private String contentHash;

	/**
	 * 来源业务记录的原始字段 JSON。
	 */
	private String rawPayload;

	/**
	 * 按本地字段及单位规范转换后的 JSON。
	 */
	private String payload;

	/**
	 * 行情或事件发生时间，使用北京时间。来源缺少明确时间时为空。
	 */
	private LocalDateTime eventAt;

	/**
	 * 采集侧首次看到该记录的时间，使用北京时间。
	 */
	private LocalDateTime firstSeenAt;

	/**
	 * 记录在本地校验入库后可读取的时间，使用北京时间。
	 */
	private LocalDateTime availableAt;

}
