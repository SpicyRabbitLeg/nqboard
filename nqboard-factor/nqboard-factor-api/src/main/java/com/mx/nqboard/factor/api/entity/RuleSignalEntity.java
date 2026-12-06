package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 表名：factor_rule_signal
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_rule_signal")
public class RuleSignalEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;
	/** 剧本 ID。 */
	private Long cardId;
	/** 触发时所用剧本版本。 */
	private Integer cardVersion;
	/** 选股日 D。 */
	private LocalDate selectionDate;
	/** 目标交易日 T。 */
	private LocalDate targetDate;
	/** 股票代码。 */
	private String stockCode;
	/** 形态版本。 */
	private String pattern;
	/** 规则事件状态。 */
	private String status;
	/** 规则触发的闭合分钟。 */
	private LocalDateTime triggerMinute;
	/** 事件首次入库时间。 */
	private LocalDateTime receivedAt;
	/** 规则参考价。 */
	private BigDecimal referencePrice;
	/** 触发快照和截至触发分钟的轨迹。 */
	private String detail;
	/** 触发后观察到的规则失效情况。 */
	private String invalidation;

}
