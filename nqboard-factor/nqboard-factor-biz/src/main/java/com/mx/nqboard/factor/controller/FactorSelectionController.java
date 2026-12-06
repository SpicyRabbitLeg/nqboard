package com.mx.nqboard.factor.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.common.security.annotation.HasPermission;
import com.mx.nqboard.factor.service.FactorResearchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import com.mx.nqboard.factor.api.vo.RankItemVO;
import com.mx.nqboard.factor.api.vo.SelectionRunVO;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
@RestController
@RequestMapping("/selection")
@RequiredArgsConstructor
@Tag(name = "申万行业选股")
@SecurityRequirement(name = HttpHeaders.AUTHORIZATION)
public class FactorSelectionController {

	private final FactorResearchService service;

	@GetMapping("/page")
	@HasPermission("factor_selection_view")
	@Operation(summary = "分页查询选股运行")
	public R<Page<SelectionRunVO>> page(@ParameterObject Page<SelectionRunEntity> page,
			@Parameter(description = "目标交易日 T")
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDate) {
		return R.ok(service.selections(page, targetDate));
	}

	@GetMapping("/{id}")
	@HasPermission("factor_selection_view")
	@Operation(summary = "查询选股运行及市场闸门")
	public R<SelectionRunVO> detail(@PathVariable("id") long id) {
		return R.ok(service.selection(id));
	}

	@GetMapping("/{id}/ranking")
	@HasPermission("factor_selection_view")
	@Operation(summary = "分页查询行业或个股排名")
	public R<Page<RankItemVO>> ranking(@PathVariable("id") long id, @ParameterObject Page<RankItemEntity> page,
			@Parameter(description = "排名类型，SECTOR 或 STOCK") @RequestParam(defaultValue = "STOCK") String kind,
			@Parameter(description = "入选状态") @RequestParam(required = false) String selectionStatus,
			@Parameter(description = "主行业代码") @RequestParam(required = false) String sectorCode) {
		return R.ok(service.ranking(page, id, kind, selectionStatus, sectorCode));
	}

}
