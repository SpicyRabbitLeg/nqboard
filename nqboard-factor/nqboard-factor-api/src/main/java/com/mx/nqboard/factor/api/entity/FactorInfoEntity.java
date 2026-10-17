package com.mx.nqboard.factor.api.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mx.nqboard.common.mybatis.base.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * <p>
 * 因子定义表
 * </p>
 *
 * @author SpicyRabbitLeg
 * @date 2026/10/17
 */
@Data
@TableName("factor_info")
@Schema(description = "因子定义")
@EqualsAndHashCode(callSuper = true)
public class FactorInfoEntity extends BaseEntity {

	private static final long serialVersionUID = 1L;

	/**
	 * 因子id
	 */
	@TableId(type = IdType.ASSIGN_ID)
	@Schema(description = "因子id")
	private Long id;

	/**
	 * 因子编码
	 */
	@NotBlank(message = "因子编码 不能为空")
	@Schema(description = "因子编码")
	private String factorCode;

	/**
	 * 因子名称
	 */
	@NotBlank(message = "因子名称 不能为空")
	@Schema(description = "因子名称")
	private String factorName;

	/**
	 * 因子类型
	 */
	@Schema(description = "因子类型")
	private String factorType;

	/**
	 * 因子表达式（计算口径）
	 */
	@Schema(description = "因子表达式（计算口径）")
	private String expression;

	/**
	 * 因子描述
	 */
	@Schema(description = "因子描述")
	private String description;

	/**
	 * 状态
	 */
	@Schema(description = "状态,0:启用,1:停用")
	private String status;

	/**
	 * 排序
	 */
	@Schema(description = "排序")
	private Integer seq;

	/**
	 * 删除标记
	 */
	@TableLogic
	@TableField(fill = FieldFill.INSERT)
	@Schema(description = "删除标记,1:已删除,0:正常")
	private String delFlag;
}
