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
 * 表名：factor_intraday_notice
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_intraday_notice")
public class IntradayNoticeEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;
	/** 公告业务主键摘要。 */
	private String noticeKey;
	/** 披露证券代码。 */
	private String stockCode;
	/** 公告日期。 */
	private LocalDate annDate;
	/** 供应商记录的披露时刻。 */
	private LocalDateTime eventAt;
	/** 本系统首次可见时刻。 */
	private LocalDateTime availableAt;
	/** 公告标题。 */
	private String title;
	/** 公告原文地址。 */
	private String url;

}
