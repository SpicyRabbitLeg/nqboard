package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * 表名：factor_rank_item
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_rank_item")
public class RankItemEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;

	/** 选股运行 ID。 */
	private Long runId;

	/** 排名对象类型。 */
	private String kind;

	/** 股票或行业代码。 */
	private String objectCode;

	/** 主行业代码。 */
	private String sectorCode;

	/** 入选、临界落选、普通合格或排除状态。 */
	private String selectionStatus;

	/** 稳定排名序号。 */
	private Integer rankNo;

	/** 合成分数。 */
	private BigDecimal score;

	/** 分项原始值、分位数及原因。 */
	private String detail;

}
