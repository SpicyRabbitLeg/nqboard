package com.mx.nqboard.factor.controller;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ArrayUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.common.log.annotation.SysLog;
import com.mx.nqboard.common.security.annotation.HasPermission;
import com.mx.nqboard.factor.api.entity.FactorInfoEntity;
import com.mx.nqboard.factor.api.vo.FactorInfoExportVO;
import com.mx.nqboard.factor.service.FactorInfoService;
import com.pig4cloud.plugin.excel.annotation.ResponseExcel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpHeaders;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * <p>
 * 因子定义管理 前端控制器
 * </p>
 *
 * @author SpicyRabbitLeg
 * @date 2026/10/17
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/factorInfo")
@Tag(description = "factorInfo", name = "因子定义管理模块")
@SecurityRequirement(name = HttpHeaders.AUTHORIZATION)
public class FactorInfoController {

	private final FactorInfoService factorInfoService;

	/**
	 * 分页查询因子定义
	 * @param page 分页对象
	 * @param factorInfo 查询条件
	 * @return 分页对象
	 */
	@Operation(summary = "分页查询", description = "分页查询")
	@GetMapping("/page")
	public R getFactorInfoPage(@ParameterObject Page<FactorInfoEntity> page,
			@ParameterObject FactorInfoEntity factorInfo) {
		return R.ok(factorInfoService.pageFactorInfos(page, factorInfo));
	}

	/**
	 * 通过条件查询因子定义
	 * @param factorInfo 查询条件
	 * @return R 对象列表
	 */
	@Operation(summary = "通过条件查询", description = "通过条件查询对象")
	@GetMapping("/details")
	public R getDetails(@ParameterObject FactorInfoEntity factorInfo) {
		return R.ok(factorInfoService.list(Wrappers.query(factorInfo)));
	}

	/**
	 * 新增因子定义
	 * @param factorInfo 因子定义
	 * @return R
	 */
	@Operation(summary = "新增因子定义", description = "新增因子定义")
	@SysLog("新增因子定义")
	@PostMapping
	@HasPermission("factor_factorInfo_add")
	public R save(@Validated @RequestBody FactorInfoEntity factorInfo) {
		return R.ok(factorInfoService.saveFactorInfo(factorInfo));
	}

	/**
	 * 修改因子定义
	 * @param factorInfo 因子定义
	 * @return R
	 */
	@Operation(summary = "修改因子定义", description = "修改因子定义")
	@SysLog("修改因子定义")
	@PutMapping
	@HasPermission("factor_factorInfo_edit")
	public R updateById(@Validated @RequestBody FactorInfoEntity factorInfo) {
		return R.ok(factorInfoService.updateFactorInfo(factorInfo));
	}

	/**
	 * 通过id删除因子定义
	 * @param ids id列表
	 * @return R
	 */
	@Operation(summary = "通过id删除因子定义", description = "通过id删除因子定义")
	@SysLog("通过id删除因子定义")
	@DeleteMapping
	@HasPermission("factor_factorInfo_del")
	public R removeById(@RequestBody Long[] ids) {
		return R.ok(factorInfoService.removeFactorInfos(ids));
	}

	/**
	 * 导出excel 表格
	 * @param factorInfo 查询条件
	 * @param ids 导出指定ID
	 * @return excel 文件流
	 */
	@Operation(summary = "导出excel 表格", description = "导出excel 表格")
	@ResponseExcel
	@GetMapping("/export")
	@HasPermission("factor_factorInfo_export")
	public List<FactorInfoExportVO> exportExcel(FactorInfoEntity factorInfo, Long[] ids) {
		return BeanUtil.copyToList(
				factorInfoService.list(Wrappers.lambdaQuery(factorInfo)
					.in(ArrayUtil.isNotEmpty(ids), FactorInfoEntity::getId, ids)),
				FactorInfoExportVO.class);
	}

}
