package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;


/**
 * 表名：factor_scenario_card
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_scenario_card")
public class ScenarioCardEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;
	/** 候选池运行 ID。 */
	private Long selectionRunId;
	/** 收盘快照 ID。 */
	private Long snapshotId;
	/** 选股日 D。 */
	private LocalDate selectionDate;
	/** 目标交易日 T。 */
	private LocalDate targetDate;
	/** 股票代码。 */
	private String stockCode;
	/** 股票名称。 */
	private String stockName;
	/** 主行业代码。 */
	private String sectorCode;
	/** 剧本状态。 */
	private String status;
	/** 当前版本。 */
	private Integer activeVersion;
	/** 冻结的入选因子、同行、基准与规则参数。 */
	private String plan;

}
