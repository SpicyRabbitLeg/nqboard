package com.mx.nqboard.factor.controller;

import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.common.security.annotation.Inner;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import com.mx.nqboard.factor.service.FactorIngestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/jobs")
@Tag(name = "因子内部作业")
public class FactorInternalJobController {

	private final FactorIngestService service;

	@Inner
	@PostMapping("/close-ingest")
	@Operation(summary = "提交当日收盘采集", hidden = true)
	public R<RunIdVO> submitClose(@RequestParam("tradeDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		return R.ok(service.submitClose(date));
	}

}
