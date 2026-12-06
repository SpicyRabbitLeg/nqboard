package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 表名：factor_scenario_version
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_scenario_version")
public class ScenarioVersionEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;
	/** 剧本 ID。 */
	private Long cardId;
	/** 剧本版本。 */
	private Integer versionNo;
	/** 生成或变更阶段。 */
	private String stage;
	/** 本版剧本状态。 */
	private String status;
	/** 本版证据可见时间。 */
	private LocalDateTime cutoff;
	/** 本版竞价、公告、状态原因与来源。 */
	private String detail;

}
