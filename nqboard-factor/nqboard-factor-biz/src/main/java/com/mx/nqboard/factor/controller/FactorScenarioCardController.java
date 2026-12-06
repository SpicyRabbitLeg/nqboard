package com.mx.nqboard.factor.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.common.security.annotation.HasPermission;
import com.mx.nqboard.factor.api.dto.ScenarioCardQueryDTO;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.api.vo.IntradayDayVO;
import com.mx.nqboard.factor.api.vo.ScenarioCardVO;
import com.mx.nqboard.factor.service.FactorIntradayQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
@Validated
@RestController
@RequestMapping("/cards")
@RequiredArgsConstructor
@Tag(name = "次日剧本")
@SecurityRequirement(name = HttpHeaders.AUTHORIZATION)
public class FactorScenarioCardController {

	private final FactorIntradayQueryService service;

	@GetMapping("/page")
	@HasPermission("factor_card_view")
	@Operation(summary = "分页查询次日剧本")
	public R<Page<ScenarioCardVO>> page(@ParameterObject Page<ScenarioCardEntity> page,
			@Validated @ParameterObject ScenarioCardQueryDTO query) {
		return R.ok(service.cards(page, query));
	}

	@GetMapping("/{id}")
	@HasPermission("factor_card_view")
	@Operation(summary = "查询次日剧本的指定版本及归档历史")
	public R<ScenarioCardVO> card(@PathVariable("id") @Positive long id,
			@Parameter(description = "归档版本号，省略时使用当前版本") @RequestParam(required = false) @Positive Integer version) {
		return R.ok(service.card(id, version));
	}

	@GetMapping("/status")
	@HasPermission("factor_card_view")
	@Operation(summary = "查看候选池等待状态和盘中来源覆盖")
	public R<IntradayDayVO> status(@Parameter(description = "目标交易日 T")
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDate) {
		return R.ok(service.status(targetDate));
	}

}
