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
import com.mx.nqboard.common.log.annotation.SysLog;
import com.mx.nqboard.common.security.util.SecurityUtils;
import com.mx.nqboard.factor.api.dto.DailyBacktestDTO;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.vo.BacktestFillVO;
import com.mx.nqboard.factor.api.vo.BacktestRunVO;
import com.mx.nqboard.factor.api.vo.ResearchOptionsVO;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * @author SpicyRabbitLeg
 */
@RestController
@RequestMapping("/backtests")
@RequiredArgsConstructor
@Tag(name = "因子日频对照回测")
@SecurityRequirement(name = HttpHeaders.AUTHORIZATION)
public class FactorBacktestController {

	private final FactorResearchService service;

	@GetMapping("/options")
	@HasPermission("factor_backtest_view")
	@Operation(summary = "查询策略版本、费用模型及本地数据范围")
	public R<ResearchOptionsVO> options() {
		return R.ok(service.options());
	}

	@PostMapping
	@HasPermission("factor_backtest_run")
	@SysLog("提交因子回测")
	@Operation(summary = "提交日频对照或组合回放任务")
	public R<RunIdVO> submit(@Validated @RequestBody DailyBacktestDTO dto) {
		return R.ok(service.submit(dto, SecurityUtils.getUser().getId().toString()));
	}

	@GetMapping("/page")
	@HasPermission("factor_backtest_view")
	@Operation(summary = "分页查询回测任务")
	public R<Page<BacktestRunVO>> page(@ParameterObject Page<BacktestRunEntity> page) {
		return R.ok(service.backtests(page));
	}

	@GetMapping("/{id}")
	@HasPermission("factor_backtest_view")
	@Operation(summary = "查询回测进度与结果")
	public R<BacktestRunVO> detail(@PathVariable("id") long id) {
		return R.ok(service.backtest(id));
	}

	@GetMapping("/{id}/fills/page")
	@HasPermission("factor_backtest_view")
	@Operation(summary = "分页查询回测成交及拒单")
	public R<Page<BacktestFillVO>> fills(@PathVariable("id") long id, @ParameterObject Page<BacktestFillEntity> page,
			@Parameter(description = "实验组代码") @RequestParam(required = false) String group,
			@Parameter(description = "证券代码") @RequestParam(required = false) String stockCode) {
		return R.ok(service.fills(page, id, group, stockCode));
	}

}
