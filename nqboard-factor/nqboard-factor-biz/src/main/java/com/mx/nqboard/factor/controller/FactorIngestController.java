package com.mx.nqboard.factor.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.common.log.annotation.SysLog;
import com.mx.nqboard.common.security.annotation.HasPermission;
import com.mx.nqboard.common.security.util.SecurityUtils;
import com.mx.nqboard.factor.api.dto.BackfillDTO;
import com.mx.nqboard.factor.api.dto.IngestQueryDTO;
import com.mx.nqboard.factor.api.dto.ReplayMinuteBackfillDTO;
import com.mx.nqboard.factor.api.entity.IngestBatchEntity;
import com.mx.nqboard.factor.api.entity.IngestGapEntity;
import com.mx.nqboard.factor.api.vo.IngestBatchVO;
import com.mx.nqboard.factor.api.vo.IngestGapVO;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import com.mx.nqboard.factor.api.vo.ReplayMinuteBackfillVO;
import com.mx.nqboard.factor.service.FactorIngestService;
import com.mx.nqboard.factor.service.ReplayMinuteArchiveService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpHeaders;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author SpicyRabbitLeg
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/ingest")
@Tag(name = "因子数据入库")
@SecurityRequirement(name = HttpHeaders.AUTHORIZATION)
public class FactorIngestController {

	private final FactorIngestService service;
	private final ReplayMinuteArchiveService replayMinutes;

	@GetMapping("/page")
	@Operation(summary = "分页查询采集批次")
	@HasPermission("factor_ingest_view")
	public R<Page<IngestBatchVO>> page(@ParameterObject Page<IngestBatchEntity> page,
									   @ParameterObject IngestQueryDTO query) {
		return R.ok(service.page(page, query));
	}

	@GetMapping("/{id}")
	@Operation(summary = "查询采集批次详情")
	@HasPermission("factor_ingest_view")
	public R<IngestBatchVO> detail(@PathVariable("id") long id) {
		return R.ok(service.detail(id));
	}

	@GetMapping("/{id}/gaps/page")
	@Operation(summary = "分页查询采集缺口")
	@HasPermission("factor_ingest_view")
	public R<Page<IngestGapVO>> gaps(@PathVariable("id") long id, @ParameterObject Page<IngestGapEntity> page) {
		return R.ok(service.gaps(page, id));
	}

	@PostMapping("/backfill")
	@Operation(summary = "提交历史数据补采")
	@HasPermission("factor_ingest_backfill")
	@SysLog("提交因子数据补采")
	public R<RunIdVO> backfill(@Validated @RequestBody BackfillDTO request) {
		return R.ok(service.backfill(SecurityUtils.getUser().getId().toString(), request));
	}

	@PostMapping("/replay-minutes")
	@Operation(summary = "归档单证券的历史分钟供组合回放使用")
	@HasPermission("factor_ingest_backfill")
	@SysLog("归档回放历史分钟")
	public R<ReplayMinuteBackfillVO> replayMinutes(@Validated @RequestBody ReplayMinuteBackfillDTO request) {
		return R.ok(replayMinutes.archive(request));
	}

}
