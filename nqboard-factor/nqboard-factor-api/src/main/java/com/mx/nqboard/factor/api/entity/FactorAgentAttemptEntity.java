package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 表名：factor_agent_attempt
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_agent_attempt")
public class FactorAgentAttemptEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;
	/** 所属工作流任务 ID。 */
	private Long jobId;
	/** 从 1 开始的尝试序号。 */
	private Integer attemptNo;
	/** 本次调用状态。 */
	private String status;
	/** 本次尝试开始时间。 */
	private LocalDateTime startedAt;
	/** 本次尝试结束时间。 */
	private LocalDateTime finishedAt;
	/** 从领取到响应或故障的时间，毫秒。 */
	private Long durationMillis;
	/** Dify 工作流运行 ID。 */
	private String workflowRunId;
	/** Dify 的结构化输出或拒绝的结果文本。 */
	private String response;
	/** 本次尝试的标准化错误代码。 */
	private String errorCode;

}
