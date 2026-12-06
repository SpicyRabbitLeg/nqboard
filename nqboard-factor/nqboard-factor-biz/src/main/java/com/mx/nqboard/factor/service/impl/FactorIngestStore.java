package com.mx.nqboard.factor.service.impl;

import com.mx.nqboard.factor.utils.FactorHash;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.OrderItem;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.factor.api.dto.IngestQueryDTO;
import com.mx.nqboard.factor.api.entity.IngestBatchEntity;
import com.mx.nqboard.factor.api.entity.IngestGapEntity;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.entity.SelectionTaskEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.api.entity.SnapshotItemEntity;
import com.mx.nqboard.factor.api.entity.SourceRecordEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.enums.IngestStatus;
import com.mx.nqboard.factor.mapper.IngestBatchMapper;
import com.mx.nqboard.factor.mapper.IngestGapMapper;
import com.mx.nqboard.factor.mapper.IngestSliceMapper;
import com.mx.nqboard.factor.mapper.SelectionTaskMapper;
import com.mx.nqboard.factor.mapper.SnapshotMapper;
import com.mx.nqboard.factor.mapper.SnapshotItemMapper;
import com.mx.nqboard.factor.mapper.SourceRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.mx.nqboard.factor.api.enums.IngestStatus.COLLECTING;
import static com.mx.nqboard.factor.api.enums.IngestStatus.QUEUED;
import static com.mx.nqboard.factor.api.enums.IngestStatus.WAITING_DATA;
import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;

/**
 * @author SpicyRabbitLeg
 */
@Repository
@RequiredArgsConstructor
public class FactorIngestStore {

	private static final Set<String> BATCH_SORT = Set.of("id", "start_date", "end_date", "dataset", "status",
			"expected_count", "received_count", "suspended_count", "gap_count", "update_time");
	private static final Set<String> GAP_SORT = Set.of("id", "trade_date", "dataset", "business_key", "reason");
	private static final int LEASE_SECONDS = 120;

	private final IngestBatchMapper batches;
	private final IngestSliceMapper slices;
	private final IngestGapMapper gaps;
	private final SourceRecordMapper records;
	private final SnapshotMapper snapshots;
	private final SnapshotItemMapper snapshotItems;
	private final SelectionTaskMapper tasks;
	private final Clock clock;

	public long submit(IngestBatchEntity batch) {
		IngestBatchEntity existing = byRequest(batch.getRequestKey());
		if (existing == null) {
			try {
				batches.insert(batch);
				return batch.getId();
			}
			catch (DuplicateKeyException ex) {
				existing = byRequest(batch.getRequestKey());
				if (existing == null) {
					throw ex;
				}
			}
		}
		if (existing.getDataset() != batch.getDataset() || !existing.getStartDate().equals(batch.getStartDate())
				|| !existing.getEndDate().equals(batch.getEndDate()) || !existing.getReason().equals(batch.getReason())) {
			throw new CheckedException("requestId 已用于不同的补采参数");
		}
		return existing.getId();
	}

	public Page<IngestBatchEntity> page(Page<IngestBatchEntity> page, IngestQueryDTO query) {
		if (query.getSource() != null && !query.getSource().isBlank()
				&& !FactorSourceCollector.TUSHARE.equals(query.getSource())) {
			page.setRecords(List.of());
			page.setTotal(0);
			return page;
		}
		LambdaQueryWrapper<IngestBatchEntity> filter = Wrappers.<IngestBatchEntity>lambdaQuery()
				.select(IngestBatchEntity::getId)
				.eq(query.getDataset() != null, IngestBatchEntity::getDataset, query.getDataset())
				.eq(query.getStatus() != null, IngestBatchEntity::getStatus, query.getStatus())
				.le(query.getTradeDate() != null, IngestBatchEntity::getStartDate, query.getTradeDate())
				.ge(query.getTradeDate() != null, IngestBatchEntity::getEndDate, query.getTradeDate());
		return delayedPage(page, filter, IngestBatchEntity::getId, batches::selectBatchIds, batches::selectPage, BATCH_SORT);
	}

	public Page<IngestGapEntity> gapPage(Page<IngestGapEntity> page, long batchId) {
		requireBatch(batchId);
		List<Long> sliceIds = batchSlices(batchId).stream().map(IngestSliceEntity::getId).toList();
		if (sliceIds.isEmpty()) {
			page.setRecords(List.of());
			page.setTotal(0);
			return page;
		}
		LambdaQueryWrapper<IngestGapEntity> filter = Wrappers.<IngestGapEntity>lambdaQuery()
				.select(IngestGapEntity::getId).in(IngestGapEntity::getSliceId, sliceIds);
		return delayedPage(page, filter, IngestGapEntity::getId, gaps::selectBatchIds, gaps::selectPage, GAP_SORT);
	}

	private <T> Page<T> delayedPage(Page<T> page, LambdaQueryWrapper<T> filter, Function<T, Long> id,
									Function<Collection<Long>, List<T>> details,
									java.util.function.BiFunction<Page<T>, LambdaQueryWrapper<T>, Page<T>> pageQuery,
									Set<String> sortable) {
		if (page.getCurrent() < 1 || page.getSize() < 1 || page.getSize() > 200) {
			throw new CheckedException("分页范围无效");
		}
		List<OrderItem> orders = new ArrayList<>(page.orders());
		if (orders.stream().anyMatch(order -> !sortable.contains(order.getColumn()))) {
			throw new CheckedException("不支持的排序字段");
		}
		if (orders.stream().noneMatch(order -> "id".equals(order.getColumn()))) {
			orders.add(OrderItem.desc("id"));
			page.setOrders(orders);
		}
		Page<T> result = pageQuery.apply(page, filter);
		List<Long> ids = result.getRecords().stream().map(id).toList();
		if (!ids.isEmpty()) {
			Map<Long, T> byId = details.apply(ids).stream().collect(Collectors.toMap(id, Function.identity()));
			result.setRecords(ids.stream().map(byId::get).filter(Objects::nonNull).toList());
		}
		return result;
	}

	public IngestBatchEntity requireBatch(long id) {
		IngestBatchEntity batch = batches.selectById(id);
		if (batch == null) {
			throw new CheckedException("采集批次不存在");
		}
		return batch;
	}

	public List<IngestSliceEntity> batchSlices(long batchId) {
		List<IngestSliceEntity> history = slices.selectList(Wrappers.<IngestSliceEntity>lambdaQuery()
				.eq(IngestSliceEntity::getBatchId, batchId)
				.orderByAsc(IngestSliceEntity::getTradeDate, IngestSliceEntity::getDataset)
				.orderByDesc(IngestSliceEntity::getId));
		Map<String, IngestSliceEntity> latest = new java.util.LinkedHashMap<>();
		history.forEach(slice -> latest.putIfAbsent(slice.getTradeDate() + ":" + slice.getDataset(), slice));
		return new ArrayList<>(latest.values());
	}

	public IngestBatchEntity claim() {
		LocalDateTime now = now();
		List<IngestBatchEntity> candidates = batches.selectList(available(now).orderByAsc(IngestBatchEntity::getId)
				.last("LIMIT 10"));
		for (IngestBatchEntity candidate : candidates) {
			if (batches.update(claimable(now).eq(IngestBatchEntity::getId, candidate.getId())
					.eq(IngestBatchEntity::getAttempt, candidate.getAttempt()).set(IngestBatchEntity::getStatus, COLLECTING)
					.set(IngestBatchEntity::getAttempt, candidate.getAttempt() + 1)
					.set(IngestBatchEntity::getLeaseUntil, now.plusSeconds(LEASE_SECONDS))
					.set(IngestBatchEntity::getUpdateTime, now)) == 1) {
				candidate.setAttempt(candidate.getAttempt() + 1);
				return candidate;
			}
		}
		return null;
	}

	private LambdaUpdateWrapper<IngestBatchEntity> claimable(LocalDateTime now) {
		return Wrappers.<IngestBatchEntity>lambdaUpdate().and(q -> q.eq(IngestBatchEntity::getStatus, QUEUED)
				.or(w -> w.eq(IngestBatchEntity::getStatus, WAITING_DATA).le(IngestBatchEntity::getRetryAt, now))
				.or(w -> w.eq(IngestBatchEntity::getStatus, COLLECTING).le(IngestBatchEntity::getLeaseUntil, now)));
	}

	private LambdaQueryWrapper<IngestBatchEntity> available(LocalDateTime now) {
		return Wrappers.<IngestBatchEntity>lambdaQuery().and(q -> q.eq(IngestBatchEntity::getStatus, QUEUED)
				.or(w -> w.eq(IngestBatchEntity::getStatus, WAITING_DATA).le(IngestBatchEntity::getRetryAt, now))
				.or(w -> w.eq(IngestBatchEntity::getStatus, COLLECTING).le(IngestBatchEntity::getLeaseUntil, now)));
	}

	public void renew(IngestBatchEntity batch) {
		LocalDateTime now = now();
		if (batches.update(owned(batch, now).set(IngestBatchEntity::getLeaseUntil, now.plusSeconds(LEASE_SECONDS))) != 1) {
			throw new StaleLease();
		}
	}

	@Transactional(rollbackFor = Exception.class)
	public IngestSliceEntity save(IngestBatchEntity batch, LocalDate date, IngestDataset dataset,
								   FactorSourceCollector.Capture capture) {
		renew(batch);
		LocalDateTime storedAt = now();
		IngestSliceEntity slice = new IngestSliceEntity();
		slice.setBatchId(batch.getId());
		slice.setAttempt(batch.getAttempt());
		slice.setTradeDate(date);
		slice.setDataset(dataset);
		slice.setSource(capture.source);
		slice.setCoverage(capture.complete() ? capture.reconstructed ? "RECONSTRUCTED" : "COMPLETE" : "PARTIAL");
		slice.setExpectedCount(capture.expected);
		slice.setReceivedCount(capture.rows.size());
		slice.setSuspendedCount(capture.suspended);
		slice.setGapCount(capture.gaps.size());
		slice.setAvailableAt(storedAt);
		slice.setError(capture.error);
		slices.insert(slice);

		List<SourceRecordEntity> captured = new ArrayList<>(capture.rows.size());
		capture.rows.forEach((key, value) -> {
			SourceRecordEntity record = new SourceRecordEntity();
			record.setSliceId(slice.getId());
			record.setBusinessKey(key);
			record.setRawPayload(value.getRaw().toString());
			record.setContentHash(FactorHash.sha256(record.getRawPayload()));
			record.setPayload(value.getPayload().toString());
			record.setEventAt(value.getEventAt());
			record.setFirstSeenAt(value.getFirstSeenAt());
			record.setAvailableAt(storedAt);
			captured.add(record);
		});
		if (!captured.isEmpty()) {
			records.insert(captured, 250);
		}
		List<IngestGapEntity> missing = new ArrayList<>(capture.gaps.size());
		capture.gaps.forEach((key, reason) -> {
			IngestGapEntity gap = new IngestGapEntity();
			gap.setBatchId(batch.getId());
			gap.setSliceId(slice.getId());
			gap.setTradeDate(date);
			gap.setDataset(dataset);
			gap.setBusinessKey(key);
			gap.setReason(reason);
			missing.add(gap);
		});
		if (!missing.isEmpty()) {
			gaps.insert(missing, 250);
		}
		return slice;
	}

	public IngestSliceEntity reusable(IngestBatchEntity batch, LocalDate date, IngestDataset dataset) {
		// Reuse completed slices from a previous attempt of this batch. A targeted repair is
		// acquired by the close job on its next attempt if it was submitted after that job.
		return slices.selectOne(Wrappers.<IngestSliceEntity>lambdaQuery().eq(IngestSliceEntity::getTradeDate, date)
				.eq(IngestSliceEntity::getDataset, dataset).eq(IngestSliceEntity::getGapCount, 0)
				.and(q -> q.eq(IngestSliceEntity::getBatchId, batch.getId())
						.or(batch.getDataset() == IngestDataset.CLOSE, repair -> repair
								.gt(IngestSliceEntity::getBatchId, batch.getId())))
				.orderByDesc(IngestSliceEntity::getId).last("LIMIT 1"));
	}

	@Transactional(rollbackFor = Exception.class)
	public IngestSliceEntity attach(IngestBatchEntity batch, IngestSliceEntity input) {
		renew(batch);
		IngestSliceEntity reference = new IngestSliceEntity();
		reference.setBatchId(batch.getId());
		reference.setAttempt(batch.getAttempt());
		reference.setRecordSliceId(input.getRecordSliceId() == null ? input.getId() : input.getRecordSliceId());
		reference.setTradeDate(input.getTradeDate());
		reference.setDataset(input.getDataset());
		reference.setSource(input.getSource());
		reference.setCoverage(input.getCoverage());
		reference.setExpectedCount(input.getExpectedCount());
		reference.setReceivedCount(input.getReceivedCount());
		reference.setSuspendedCount(input.getSuspendedCount());
		reference.setGapCount(0);
		reference.setAvailableAt(input.getAvailableAt());
		reference.setError(input.getError());
		slices.insert(reference);
		return reference;
	}

	public List<SourceRecordEntity> records(long sliceId) {
		return records.selectList(Wrappers.<SourceRecordEntity>lambdaQuery()
				.select(SourceRecordEntity::getBusinessKey, SourceRecordEntity::getPayload)
				.eq(SourceRecordEntity::getSliceId, sliceId));
	}

	@Transactional(rollbackFor = Exception.class)
	public long publish(IngestBatchEntity batch, LocalDate day, LocalDate target, String manifest,
						Map<IngestDataset, Long> inputs) {
		renew(batch);
		SnapshotEntity existing = snapshots.selectOne(Wrappers.<SnapshotEntity>lambdaQuery()
				.eq(SnapshotEntity::getTradeDate, day));
		if (existing != null) {
			return existing.getId();
		}
		SnapshotEntity snapshot = new SnapshotEntity();
		snapshot.setBatchId(batch.getId());
		snapshot.setTradeDate(day);
		snapshot.setTargetDate(target);
		snapshot.setManifest(manifest);
		snapshot.setAvailableAt(now());
		snapshots.insert(snapshot);
		inputs.forEach((dataset, sliceId) -> {
			SnapshotItemEntity input = new SnapshotItemEntity();
			input.setSnapshotId(snapshot.getId());
			input.setDataset(dataset);
			input.setSliceId(sliceId);
			snapshotItems.insert(input);
		});
		SelectionTaskEntity task = new SelectionTaskEntity();
		task.setSnapshotId(snapshot.getId());
		task.setTargetDate(target);
		task.setStatus("PENDING");
		tasks.insert(task);
		return snapshot.getId();
	}

	public void finish(IngestBatchEntity batch, IngestStatus status, Long snapshotId, String error, Totals totals) {
		LocalDateTime now = now();
		LocalDateTime retryAt = status == WAITING_DATA && batch.getAttempt() < 4
				? now.plusMinutes(5L * batch.getAttempt()) : null;
		if (batches.update(owned(batch, now)
				.set(IngestBatchEntity::getStatus, status).set(IngestBatchEntity::getSnapshotId, snapshotId)
				.set(IngestBatchEntity::getError, error).set(IngestBatchEntity::getLeaseUntil, null)
				.set(IngestBatchEntity::getRetryAt, retryAt).set(IngestBatchEntity::getUpdateTime, now)
				.set(IngestBatchEntity::getExpectedCount, totals.getExpected())
				.set(IngestBatchEntity::getReceivedCount, totals.getReceived())
				.set(IngestBatchEntity::getSuspendedCount, totals.getSuspended())
				.set(IngestBatchEntity::getGapCount, totals.getGaps())) != 1) {
			throw new StaleLease();
		}
	}

	public void wakeClose(LocalDate start, LocalDate end) {
		LocalDateTime now = now();
		batches.update(Wrappers.<IngestBatchEntity>lambdaUpdate()
				.eq(IngestBatchEntity::getDataset, IngestDataset.CLOSE).eq(IngestBatchEntity::getStatus, WAITING_DATA)
				.le(IngestBatchEntity::getStartDate, end).ge(IngestBatchEntity::getEndDate, start)
				.set(IngestBatchEntity::getRetryAt, now));
	}

	private IngestBatchEntity byRequest(String requestKey) {
		return batches.selectOne(Wrappers.<IngestBatchEntity>lambdaQuery()
				.eq(IngestBatchEntity::getRequestKey, requestKey));
	}

	private LambdaUpdateWrapper<IngestBatchEntity> owned(IngestBatchEntity batch, LocalDateTime now) {
		return Wrappers.<IngestBatchEntity>lambdaUpdate().eq(IngestBatchEntity::getStatus, COLLECTING)
				.eq(IngestBatchEntity::getId, batch.getId()).eq(IngestBatchEntity::getAttempt, batch.getAttempt())
				.gt(IngestBatchEntity::getLeaseUntil, now);
	}

	private LocalDateTime now() {
		return LocalDateTime.ofInstant(clock.instant(), SHANGHAI);
	}

	@Value
	static class Totals {

		int expected;
		int received;
		int suspended;
		int gaps;

	}

	static class StaleLease extends RuntimeException {
	}

}
