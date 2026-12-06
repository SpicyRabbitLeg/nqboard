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
 * 表名：factor_agent_job
 *
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@TableName("factor_agent_job")
public class FactorAgentJobEntity extends BaseEntity {

	/** 自增主键。 */
	@TableId(type = IdType.AUTO)
	private Long id;
	/** 任务关联的规则事件或剧本 ID。 */
	private Long targetId;
	/** 工作流任务名称。 */
	private String task;
	/** 任务绑定的剧本版本号。 */
	private Integer cardVersion;
	/** 目标交易日 T。 */
	private LocalDate targetDate;
	/** 任务状态。 */
	private String status;
	/** 冻结的工作流输入及证据集合。 */
	private String request;
	/** 入队时冻结的工作流、模型及提示词标识。 */
	private String deployment;
	/** 本任务最晚可采用结果的时间。 */
	private LocalDateTime deadline;
	/** 可领取或复查任务的时间。 */
	private LocalDateTime availableAt;
	/** 当前执行租约的到期时间。 */
	private LocalDateTime leaseUntil;
	/** 当前执行租约标识。 */
	private String leaseToken;
	/** 已发起或领取的尝试次数。 */
	private Integer attemptCount;
	/** 契约校验通过的结构化工作流结果。 */
	private String result;
	/** 失败或无法发布的原因代码。 */
	private String errorCode;
	/** 工作流响应返回时间。 */
	private LocalDateTime returnedAt;
	/** NQBoard 完成复核的时间。 */
	private LocalDateTime finishedAt;
	/** Dify 工作流运行 ID。 */
	private String workflowRunId;

}
