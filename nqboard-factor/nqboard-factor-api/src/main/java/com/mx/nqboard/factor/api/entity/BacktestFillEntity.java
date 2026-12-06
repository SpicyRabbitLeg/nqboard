package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 表名：factor_backtest_fill
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_backtest_fill")
public class BacktestFillEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/** 回测运行 ID。 */
	private Long runId;

	/** 写入该流水的回测执行序号。 */
	private Integer attempt;

	/** 实验组代码。 */
	private String runGroup;

	/** 证券代码。 */
	private String stockCode;

	/** 生成该委托的选股日 D。 */
	private LocalDate signalDate;

	/** 尝试成交的交易日。 */
	private LocalDate tradeDate;

	/** 买卖方向。 */
	private String side;

	/** 未成交原因，为空表示成交。 */
	private String reason;

	/** 成交股数。 */
	private Long quantity;

	/** 模拟成交价格，单位元。 */
	private BigDecimal price;

	/** 成交费用，单位元。 */
	private BigDecimal fee;

	/** 复权因子变化对应的等价权益金额，单位元。 */
	private BigDecimal adjustment;

	/** 产生该委托的选股日快照 ID。 */
	private Long snapshotId;

	/** 用于成交判断的来源日线记录 ID。 */
	private Long barRecordId;

	/** 持久化到流水证据扩展表的 JSON。 */
	@TableField(exist = false)
	private String replayTrace;

}
