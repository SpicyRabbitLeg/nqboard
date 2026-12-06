package com.mx.nqboard.factor.controller;

import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.common.security.annotation.Inner;
import com.mx.nqboard.factor.api.dto.ResearchDailyDTO;
import com.mx.nqboard.factor.api.dto.ResearchMinutesDTO;
import com.mx.nqboard.factor.api.dto.ResearchSelectionDTO;
import com.mx.nqboard.factor.api.dto.ResearchNoticesDTO;
import com.mx.nqboard.factor.api.vo.ResearchQueryVO;
import com.mx.nqboard.factor.config.FactorResearchToolProperties;
import com.mx.nqboard.factor.service.FactorResearchToolService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.function.Supplier;

@Inner(false)
@RestController
@RequestMapping("/research-tools")
@RequiredArgsConstructor
@Tag(name = "独立研究 Agent 只读工具")
public class FactorResearchToolController {

	static final String KEY_HEADER = "X-Factor-Research-Key";
	private final FactorResearchToolProperties properties;
	private final FactorResearchToolService service;

	@GetMapping("/daily")
	@Operation(operationId = "query_factor_daily", summary = "查询已闭合的 A 股或指数日线")
	public ResponseEntity<R<ResearchQueryVO>> daily(@RequestHeader(value = KEY_HEADER, required = false) String key,
			@Validated @ParameterObject ResearchDailyDTO request) {
		return read(key, () -> service.daily(request));
	}

	@GetMapping("/minutes")
	@Operation(operationId = "query_factor_minutes", summary = "查询单日已闭合的一分钟行情")
	public ResponseEntity<R<ResearchQueryVO>> minutes(@RequestHeader(value = KEY_HEADER, required = false) String key,
			@Validated @ParameterObject ResearchMinutesDTO request) {
		return read(key, () -> service.minutes(request));
	}

	@GetMapping("/selection")
	@Operation(operationId = "query_factor_selection", summary = "查询已发布的选股、个股因子及申万行业排名")
	public ResponseEntity<R<ResearchQueryVO>> selection(@RequestHeader(value = KEY_HEADER, required = false) String key,
			@Validated @ParameterObject ResearchSelectionDTO request) {
		return read(key, () -> service.selection(request));
	}

	@GetMapping("/notices")
	@Operation(operationId = "query_factor_notices", summary = "查询已归档的上市公司公告")
	public ResponseEntity<R<ResearchQueryVO>> notices(@RequestHeader(value = KEY_HEADER, required = false) String key,
			@Validated @ParameterObject ResearchNoticesDTO request) {
		return read(key, () -> service.notices(request));
	}

	// The key authorizes these read-only tool routes and is separate from user OAuth credentials.
	private ResponseEntity<R<ResearchQueryVO>> read(String provided, Supplier<ResearchQueryVO> fetch) {
		String secret = properties.getKey();
		if (!properties.isEnabled() || secret == null || secret.isBlank() || secret.length() < 32) {
			return ResponseEntity.status(404).body(R.failed("研究工具未启用"));
		}
		if (provided == null || !MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8),
				provided.getBytes(StandardCharsets.UTF_8))) {
			return ResponseEntity.status(401).body(R.failed("研究工具认证失败"));
		}
		return ResponseEntity.ok(R.ok(fetch.get()));
	}

}
