package com.mx.nqboard.factor.api.vo;

import cn.idev.excel.annotation.ExcelProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 因子导出excel
 *
 * @author SpicyRabbitLeg
 * @date 2026/10/17
 */
@Data
@Schema(description = "因子导出excel")
public class FactorInfoExportVO {

	/**
	 * 业务id
	 */
	@Schema(description = "id")
	@ExcelProperty("业务id")
	private Long id;

	/**
	 * 因子编码
	 */
	@Schema(description = "因子编码")
	@ExcelProperty("因子编码")
	private String factorCode;

	/**
	 * 因子名称
	 */
	@Schema(description = "因子名称")
	@ExcelProperty("因子名称")
	private String factorName;

	/**
	 * 因子类型
	 */
	@Schema(description = "因子类型")
	@ExcelProperty("因子类型")
	private String factorType;

	/**
	 * 因子表达式
	 */
	@Schema(description = "因子表达式")
	@ExcelProperty("因子表达式")
	private String expression;

	/**
	 * 因子描述
	 */
	@Schema(description = "因子描述")
	@ExcelProperty("因子描述")
	private String description;

	/**
	 * 状态
	 */
	@Schema(description = "状态,0:启用,1:停用")
	@ExcelProperty("状态")
	private String status;

	/**
	 * 创建时间
	 */
	@Schema(description = "创建时间")
	@ExcelProperty("创建时间")
	private LocalDateTime createTime;

}
