package com.mx.nqboard.factor.service.impl;

import com.mx.nqboard.factor.utils.FactorHash;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.factor.api.dto.BackfillDTO;
import com.mx.nqboard.factor.api.dto.IngestQueryDTO;
import com.mx.nqboard.factor.api.entity.IngestBatchEntity;
import com.mx.nqboard.factor.api.entity.IngestGapEntity;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.enums.IngestStatus;
import com.mx.nqboard.factor.api.vo.IngestBatchVO;
import com.mx.nqboard.factor.api.vo.IngestGapVO;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import com.mx.nqboard.factor.config.FactorIngestProperties;
import com.mx.nqboard.factor.service.FactorIngestService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;

/**
 * @author SpicyRabbitLeg
 */
@Service
@RequiredArgsConstructor
public class FactorIngestServiceImpl implements FactorIngestService {

	private final FactorIngestStore store;
	private final FactorIngestProperties properties;
	private final Clock factorClock;

	@Override
	public RunIdVO submitClose(LocalDate tradeDate) {
		LocalDate today = LocalDate.now(factorClock.withZone(SHANGHAI));
		if (!today.equals(tradeDate)) {
			throw new CheckedException("收盘调度日期必须为北京时间当天，历史日期通过补采提交");
		}
		return submit("quartz", "close:" + tradeDate, IngestDataset.CLOSE, tradeDate, tradeDate, "每日收盘采集");
	}

	@Override
	public RunIdVO backfill(String caller, BackfillDTO request) {
		long days = ChronoUnit.DAYS.between(request.getStartDate(), request.getEndDate()) + 1;
		if (days < 1 || days > properties.getMaxBackfillDays()
				|| request.getEndDate().isAfter(LocalDate.now(factorClock.withZone(SHANGHAI)))) {
			throw new CheckedException("补采日期范围无效，单次最多 " + properties.getMaxBackfillDays() + " 天");
		}
		return submit(caller, "backfill:" + caller + ":" + request.getRequestId(), request.getDataset(),
				request.getStartDate(), request.getEndDate(), request.getReason().strip());
	}

	private RunIdVO submit(String caller, String key, IngestDataset dataset, LocalDate start, LocalDate end, String reason) {
		IngestBatchEntity batch = new IngestBatchEntity();
		batch.setCaller(caller);
		batch.setRequestKey(FactorHash.sha256(key));
		batch.setDataset(dataset);
		batch.setStartDate(start);
		batch.setEndDate(end);
		batch.setReason(reason);
		batch.setStatus(IngestStatus.QUEUED);
		return new RunIdVO(Long.toString(store.submit(batch)));
	}

	@Override
	public Page<IngestBatchVO> page(Page<IngestBatchEntity> page, IngestQueryDTO query) {
		Page<IngestBatchEntity> result = store.page(page, query);
		Page<IngestBatchVO> response = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
		response.setRecords(result.getRecords().stream().map(batch -> toVO(batch, List.of())).toList());
		return response;
	}

	@Override
	public IngestBatchVO detail(long batchId) {
		return toVO(store.requireBatch(batchId), store.batchSlices(batchId));
	}

	@Override
	public Page<IngestGapVO> gaps(Page<IngestGapEntity> page, long batchId) {
		Page<IngestGapEntity> result = store.gapPage(page, batchId);
		Page<IngestGapVO> response = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
		response.setRecords(result.getRecords().stream().map(gap -> new IngestGapVO(gap.getId().toString(),
				gap.getTradeDate(), gap.getDataset(), gap.getBusinessKey(), gap.getReason())).toList());
		return response;
	}

	private IngestBatchVO toVO(IngestBatchEntity batch, List<IngestSliceEntity> slices) {
		return new IngestBatchVO(batch.getId().toString(), batch.getDataset(), FactorSourceCollector.TUSHARE,
				batch.getStartDate(), batch.getEndDate(), batch.getStatus(), batch.getExpectedCount(),
				batch.getReceivedCount(), batch.getSuspendedCount(), batch.getGapCount(),
				batch.getSnapshotId() == null ? null : batch.getSnapshotId().toString(), offset(batch.getUpdateTime()),
				batch.getError(), slices.stream().map(slice -> new IngestBatchVO.SliceVO(slice.getId().toString(),
						slice.getTradeDate(), slice.getDataset(), slice.getSource(), slice.getCoverage(),
						slice.getExpectedCount(), slice.getReceivedCount(), slice.getSuspendedCount(), slice.getGapCount(),
						offset(slice.getAvailableAt()), slice.getError())).toList());
	}

	private OffsetDateTime offset(LocalDateTime value) {
		return value == null ? null : value.atZone(SHANGHAI).toOffsetDateTime();
	}

}
