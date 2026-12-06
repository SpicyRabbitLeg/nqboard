package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.entity.IngestBatchEntity;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.enums.IngestStatus;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.mx.nqboard.factor.api.enums.IngestDataset.ADJ_FACTOR;
import static com.mx.nqboard.factor.api.enums.IngestDataset.CALENDAR;
import static com.mx.nqboard.factor.api.enums.IngestDataset.CLOSE;
import static com.mx.nqboard.factor.api.enums.IngestDataset.DAILY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.DAILY_BASIC;
import static com.mx.nqboard.factor.api.enums.IngestDataset.INDEX_DAILY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.NEWS;
import static com.mx.nqboard.factor.api.enums.IngestDataset.RISK_WARNING;
import static com.mx.nqboard.factor.api.enums.IngestDataset.SECTOR_MEMBER;
import static com.mx.nqboard.factor.api.enums.IngestDataset.SECURITY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.STK_LIMIT;
import static com.mx.nqboard.factor.api.enums.IngestDataset.SUSPENSION;

/**
 * @author SpicyRabbitLeg
 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "factor.ingest.enabled", havingValue = "true")
public class FactorIngestWorker {

	private static final List<IngestDataset> CLOSE_DATASETS = List.of(SECURITY, SUSPENSION, RISK_WARNING,
			DAILY, DAILY_BASIC, ADJ_FACTOR, STK_LIMIT, SECTOR_MEMBER, INDEX_DAILY, NEWS);
	private static final Set<IngestDataset> NEED_SECURITY = Set.of(RISK_WARNING, DAILY, DAILY_BASIC, ADJ_FACTOR,
			STK_LIMIT, SECTOR_MEMBER);
	private static final Set<IngestDataset> NEED_SUSPENSION = Set.of(DAILY, DAILY_BASIC, ADJ_FACTOR, STK_LIMIT);

	private final FactorIngestStore store;
	private final FactorSourceCollector collector;
	private final ObjectMapper objectMapper;
	private final Clock factorClock;

	@Scheduled(fixedDelayString = "${factor.ingest.poll-millis:5000}", scheduler = "factorIngestScheduler")
	public void poll() {
		IngestBatchEntity batch = store.claim();
		if (batch == null) {
			return;
		}
		try {
			process(batch);
		}
		catch (FactorIngestStore.StaleLease ignored) {
			log.info("Factor 采集批次 {} 已被其他工作线程接管", batch.getId());
		}
		catch (RuntimeException ex) {
			log.error("Factor 采集批次 {} 执行失败，异常类型 {}", batch.getId(), ex.getClass().getSimpleName());
			boolean retry = ex instanceof DuplicateKeyException;
			store.finish(batch, retry ? IngestStatus.WAITING_DATA : IngestStatus.FAILED, null,
					retry ? "CONCURRENT_SNAPSHOT_PUBLICATION" : "BATCH_EXECUTION_FAILED", totals(store.batchSlices(batch.getId())));
		}
	}

	private void process(IngestBatchEntity batch) {
		Instant[] lastHeartbeat = {factorClock.instant()};
		FactorSourceCollector.Session session = collector.session(() -> {
			Instant now = factorClock.instant();
			if (Duration.between(lastHeartbeat[0], now).toSeconds() >= 15) {
				store.renew(batch);
				lastHeartbeat[0] = now;
			}
		});
		boolean pending = false;
		boolean processed = false;
		Long snapshotId = null;
		String error = null;
		Map<Long, IngestSliceEntity> touched = new HashMap<>();
		for (LocalDate day = batch.getStartDate(); !day.isAfter(batch.getEndDate()); day = day.plusDays(1)) {
			DayRun result = processDay(batch, day, session);
			result.getSlices().values().forEach(slice -> touched.put(slice.getId(), slice));
			pending |= result.isPending();
			processed |= result.isProcessed();
			if (result.getSnapshotId() != null) {
				snapshotId = result.getSnapshotId();
			}
			if (result.getError() != null) {
				error = result.getError();
			}
		}
		IngestStatus status = pending ? IngestStatus.WAITING_DATA : processed ? IngestStatus.READY : IngestStatus.SKIPPED;
		store.finish(batch, status, snapshotId, error, totals(touched.values()));
		if (status == IngestStatus.READY && batch.getDataset() != CLOSE && batch.getDataset() != NEWS) {
			store.wakeClose(batch.getStartDate(), batch.getEndDate());
		}
		log.info("Factor 采集批次 {} 完成，状态 {}，快照 {}", batch.getId(), status, snapshotId);
	}

	private DayRun processDay(IngestBatchEntity batch, LocalDate day, FactorSourceCollector.Session session) {
		Map<IngestDataset, IngestSliceEntity> slices = new EnumMap<>(IngestDataset.class);
		IngestDataset requested = batch.getDataset();
		IngestSliceEntity calendar = acquire(batch, day, CALENDAR, session, Map.of(), Set.of(), slices);
		Map<String, ObjectNode> calendarRows = load(calendar);
		Boolean trading = tradingDay(day, calendarRows);
		if (requested == CALENDAR) {
			return new DayRun(slices, trading == null, trading != null, null,
					trading == null ? "CALENDAR_NOT_READY" : null);
		}
		if (requested == NEWS || requested == CLOSE && Boolean.FALSE.equals(trading)) {
			IngestSliceEntity news = acquire(batch, day, NEWS, session, Map.of(), Set.of(), slices);
			return new DayRun(slices, requested == NEWS && !complete(news), requested == NEWS, null, news.getError());
		}
		if (trading == null) {
			return new DayRun(slices, true, false, null, "CALENDAR_NOT_READY");
		}
		if (!trading && requested != SECURITY && requested != RISK_WARNING && requested != SECTOR_MEMBER) {
			return new DayRun(slices, false, false, null, null);
		}

		List<IngestDataset> datasets = requested == CLOSE ? CLOSE_DATASETS : List.of(requested);
		Map<String, ObjectNode> active = Map.of();
		Set<String> suspended = Set.of();
		if (requested == CLOSE || NEED_SECURITY.contains(requested)) {
			active = load(acquire(batch, day, SECURITY, session, Map.of(), Set.of(), slices));
		}
		if (requested == CLOSE || NEED_SUSPENSION.contains(requested)) {
			suspended = load(acquire(batch, day, SUSPENSION, session, Map.of(), Set.of(), slices)).values().stream()
					.filter(row -> row.path("suspended_all_day").asBoolean())
					.map(row -> row.path("ts_code").asText()).collect(Collectors.toSet());
		}
		for (IngestDataset dataset : datasets) {
			acquire(batch, day, dataset, session, active, suspended, slices);
		}
		boolean pending = slices.entrySet().stream().anyMatch(entry -> entry.getKey() != CALENDAR
				&& entry.getKey() != NEWS && !complete(entry.getValue()));
		if (pending) {
			return new DayRun(slices, true, true, null, "REQUIRED_DATA_INCOMPLETE");
		}
		if (requested != CLOSE) {
			return new DayRun(slices, false, true, null, null);
		}
		LocalDate next = nextTradingDay(day, calendarRows);
		if (next == null) {
			return new DayRun(slices, true, true, null, "TARGET_DATE_UNKNOWN");
		}
		ObjectNode manifest = objectMapper.createObjectNode();
		Map<IngestDataset, Long> inputs = new EnumMap<>(IngestDataset.class);
		slices.forEach((dataset, slice) -> {
			if (complete(slice) || dataset == CALENDAR) {
				manifest.put(dataset.name(), slice.getId().toString());
				inputs.put(dataset, slice.getId());
			}
		});
		manifest.put("sector_classification", "SW2021");
		manifest.put("history_mode", "RECONSTRUCTED_WHEN_SOURCE_AVAILABILITY_IS_UNKNOWN");
		long snapshotId = store.publish(batch, day, next, manifest.toString(), inputs);
		IngestSliceEntity news = slices.get(NEWS);
		return new DayRun(slices, false, true, snapshotId, news.getError());
	}

	private IngestSliceEntity acquire(IngestBatchEntity batch, LocalDate date, IngestDataset dataset,
									  FactorSourceCollector.Session session, Map<String, ObjectNode> active,
									  Set<String> suspended, Map<IngestDataset, IngestSliceEntity> acquired) {
		return acquired.computeIfAbsent(dataset, key -> {
			IngestSliceEntity saved = store.reusable(batch, date, dataset);
			if (saved == null) {
				return store.save(batch, date, dataset, session.collect(dataset, date, active, suspended));
			}
			return saved.getBatchId().equals(batch.getId()) ? saved : store.attach(batch, saved);
		});
	}

	private Map<String, ObjectNode> load(IngestSliceEntity slice) {
		Map<String, ObjectNode> rows = new HashMap<>();
		long recordSliceId = slice.getRecordSliceId() == null ? slice.getId() : slice.getRecordSliceId();
		store.records(recordSliceId).forEach(record -> {
			try {
				rows.put(record.getBusinessKey(), (ObjectNode) objectMapper.readTree(record.getPayload()));
			}
			catch (JsonProcessingException ex) {
				throw new IllegalStateException("Invalid factor record payload", ex);
			}
		});
		return rows;
	}

	static Boolean tradingDay(LocalDate date, Map<String, ObjectNode> calendar) {
		ObjectNode sh = calendar.get("SSE:" + date);
		ObjectNode sz = calendar.get("SZSE:" + date);
		if (sh == null || sz == null || sh.path("is_open").asInt(-1) != sz.path("is_open").asInt(-2)) {
			return null;
		}
		return sh.path("is_open").asInt() == 1;
	}

	static LocalDate nextTradingDay(LocalDate date, Map<String, ObjectNode> calendar) {
		for (LocalDate day = date.plusDays(1); !day.isAfter(date.plusDays(35)); day = day.plusDays(1)) {
			Boolean open = tradingDay(day, calendar);
			if (open == null) {
				return null;
			}
			if (open) {
				return day;
			}
		}
		return null;
	}

	private static boolean complete(IngestSliceEntity slice) {
		return slice.getGapCount() == 0;
	}

	private static FactorIngestStore.Totals totals(java.util.Collection<IngestSliceEntity> slices) {
		return new FactorIngestStore.Totals(slices.stream().mapToInt(IngestSliceEntity::getExpectedCount).sum(),
				slices.stream().mapToInt(IngestSliceEntity::getReceivedCount).sum(),
				slices.stream().mapToInt(IngestSliceEntity::getSuspendedCount).sum(),
				slices.stream().mapToInt(IngestSliceEntity::getGapCount).sum());
	}

	@Value
	private static class DayRun {

		Map<IngestDataset, IngestSliceEntity> slices;
		boolean pending;
		boolean processed;
		Long snapshotId;
		String error;

	}

}
