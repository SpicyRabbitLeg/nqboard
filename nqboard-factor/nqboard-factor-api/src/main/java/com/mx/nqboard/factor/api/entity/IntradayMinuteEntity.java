package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 表名：factor_intraday_minute
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_intraday_minute")
public class IntradayMinuteEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;
	/** 行情标的代码。 */
	private String stockCode;
	/** 闭合分钟结束时刻。 */
	private LocalDateTime minuteEnd;
	/** 首次采到该版本的时刻。 */
	private LocalDateTime availableAt;
	/** 来源接口。 */
	private String source;
	/** 行情版本指纹。 */
	private String contentHash;
	/** 分钟开盘价。 */
	private BigDecimal openPrice;
	/** 分钟最高价。 */
	private BigDecimal highPrice;
	/** 分钟最低价。 */
	private BigDecimal lowPrice;
	/** 分钟收盘价。 */
	private BigDecimal closePrice;
	/** 分钟区间成交量 股。 */
	private BigDecimal volume;
	/** 分钟区间成交额 元。 */
	private BigDecimal amount;

}
