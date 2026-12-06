package com.mx.nqboard.factor.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.common.security.annotation.HasPermission;
import com.mx.nqboard.factor.api.dto.IntradayQueryDTO;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.vo.RuleSignalVO;
import com.mx.nqboard.factor.api.vo.SignalChangesVO;
import com.mx.nqboard.factor.service.FactorIntradayQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpHeaders;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author SpicyRabbitLeg
 */
@Validated
@RestController
@RequestMapping("/signals")
@RequiredArgsConstructor
@Tag(name = "盘中规则事件")
@SecurityRequirement(name = HttpHeaders.AUTHORIZATION)
public class FactorRuleSignalController {

	private final FactorIntradayQueryService service;

	@GetMapping("/page")
	@HasPermission("factor_signal_view")
	@Operation(summary = "分页查询盘中规则事件")
	public R<Page<RuleSignalVO>> page(@ParameterObject Page<RuleSignalEntity> page,
			@Validated @ParameterObject IntradayQueryDTO query) {
		return R.ok(service.signals(page, query));
	}

	@GetMapping("/{id}")
	@HasPermission("factor_signal_view")
	@Operation(summary = "查看盘中规则事件及触发时的行情证据")
	public R<RuleSignalVO> detail(@PathVariable("id") @Positive long id) {
		return R.ok(service.signal(id));
	}

	@GetMapping("/changes")
	@HasPermission("factor_signal_view")
	@Operation(summary = "按持久化游标补拉规则事件变更")
	public R<SignalChangesVO> changes(
			@Parameter(description = "上次已处理的游标，初次传 0") @RequestParam(defaultValue = "0") @PositiveOrZero long afterCursor,
			@Parameter(description = "补拉数量，1 到 100") @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
		return R.ok(service.changes(afterCursor, limit));
	}

}
