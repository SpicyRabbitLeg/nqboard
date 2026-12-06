package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.api.entity.SnapshotItemEntity;
import com.mx.nqboard.factor.api.entity.SourceRecordEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.mapper.IngestSliceMapper;
import com.mx.nqboard.factor.mapper.SnapshotItemMapper;
import com.mx.nqboard.factor.mapper.SnapshotMapper;
import com.mx.nqboard.factor.mapper.SourceRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.mx.nqboard.factor.api.enums.IngestDataset.CALENDAR;
import static com.mx.nqboard.factor.api.enums.IngestDataset.DAILY;

/**
 * @author SpicyRabbitLeg
 */
@Repository
@RequiredArgsConstructor
public class FactorDailyDataStore {

	private final SnapshotMapper snapshots;
	private final SnapshotItemMapper items;
	private final IngestSliceMapper slices;
	private final SourceRecordMapper records;
	private final ObjectMapper mapper;

	public SnapshotEntity snapshot(long id) {
		return snapshots.selectById(id);
	}

	public SnapshotEntity snapshot(LocalDate date, LocalDateTime cutoff) {
		return snapshots.selectOne(lambdaQuery(SnapshotEntity.class).eq(SnapshotEntity::getTradeDate, date)
				.le(SnapshotEntity::getAvailableAt, cutoff));
	}

	public SnapshotEntity edge(boolean first) {
		return snapshots.selectOne(lambdaQuery(SnapshotEntity.class)
				.select(SnapshotEntity::getTradeDate).orderBy(true, first, SnapshotEntity::getTradeDate).last("LIMIT 1"));
	}

	public Map<IngestDataset, IngestSliceEntity> snapshotInputs(long snapshotId) {
		Map<Long, IngestDataset> ids = items.selectList(lambdaQuery(SnapshotItemEntity.class)
				.eq(SnapshotItemEntity::getSnapshotId, snapshotId)).stream()
				.collect(Collectors.toMap(SnapshotItemEntity::getSliceId, SnapshotItemEntity::getDataset));
		Map<IngestDataset, IngestSliceEntity> found = new EnumMap<>(IngestDataset.class);
		if (!ids.isEmpty()) {
			slices.selectByIds(ids.keySet()).forEach(slice -> found.put(ids.get(slice.getId()), slice));
		}
		return found;
	}

	public IngestSliceEntity input(LocalDate date, IngestDataset dataset, LocalDateTime cutoff) {
		return slices.selectOne(lambdaQuery(IngestSliceEntity.class).eq(IngestSliceEntity::getTradeDate, date)
				.eq(IngestSliceEntity::getDataset, dataset).eq(IngestSliceEntity::getGapCount, 0)
				.le(IngestSliceEntity::getAvailableAt, cutoff).orderByDesc(IngestSliceEntity::getId).last("LIMIT 1"));
	}

	public Map<String, Row> rows(IngestSliceEntity slice) {
		if (slice == null) {
			return Map.of();
		}
		return readRows(List.of(recordSliceId(slice))).stream()
				.collect(Collectors.toMap(SourceRecordEntity::getBusinessKey, this::toRow, (first, last) -> last,
						LinkedHashMap::new));
	}

	public Row symbolRow(IngestSliceEntity slice, String symbol) {
		if (slice == null) {
			return null;
		}
		SourceRecordEntity row = records.selectOne(lambdaQuery(SourceRecordEntity.class)
				.select(SourceRecordEntity::getId, SourceRecordEntity::getPayload)
				.eq(SourceRecordEntity::getSliceId, recordSliceId(slice)).eq(SourceRecordEntity::getBusinessKey, symbol));
		return row == null ? null : toRow(row);
	}

	public Map<String, Bar> bars(IngestSliceEntity slice) {
		Map<String, Bar> result = new HashMap<>();
		rows(slice).forEach((key, row) -> result.put(key, new Bar(row.getId(), number(row, "open"),
				number(row, "high"), number(row, "low"), number(row, "close"),
				number(row, "pre_close"), number(row, "amount_yuan"))));
		return result;
	}

	public IngestSliceEntity dailyInput(LocalDate date, LocalDateTime cutoff) {
		SnapshotEntity snapshot = snapshot(date, cutoff);
		if (snapshot != null) {
			IngestSliceEntity frozen = snapshotInputs(snapshot.getId()).get(DAILY);
			if (frozen != null) {
				return frozen;
			}
		}
		return input(date, DAILY, cutoff);
	}

	public Calendar calendar(LocalDate from, LocalDate to, LocalDateTime cutoff) {
		Map<LocalDate, IngestSliceEntity> byDate = new LinkedHashMap<>();
		slices.selectList(lambdaQuery(IngestSliceEntity.class).eq(IngestSliceEntity::getDataset, CALENDAR)
						.between(IngestSliceEntity::getTradeDate, from.minusDays(35), to.plusDays(7))
						.le(IngestSliceEntity::getAvailableAt, cutoff).orderByDesc(IngestSliceEntity::getId))
				.forEach(slice -> byDate.putIfAbsent(slice.getTradeDate(), slice));
		List<Long> ids = byDate.values().stream().map(this::recordSliceId).distinct().toList();
		Map<Long, Integer> priority = new HashMap<>();
		for (int index = 0; index < ids.size(); index++) {
			priority.put(ids.get(index), index);
		}
		Map<String, Boolean> marketDays = new HashMap<>();
		for (int left = 0; left < ids.size(); left += 80) {
			List<SourceRecordEntity> rows = readRows(ids.subList(left, Math.min(left + 80, ids.size())));
			rows.sort(java.util.Comparator.comparingInt(row -> priority.get(row.getSliceId())));
			for (SourceRecordEntity row : rows) {
				boolean open = toRow(row).getPayload().path("is_open").asInt() == 1;
				marketDays.putIfAbsent(row.getBusinessKey(), open);
			}
		}
		NavigableMap<LocalDate, Boolean> days = new TreeMap<>();
		for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
			Boolean shanghai = marketDays.get("SSE:" + date);
			if (shanghai != null && shanghai.equals(marketDays.get("SZSE:" + date))) {
				days.put(date, shanghai);
			}
		}
		return new Calendar(days);
	}

	private List<SourceRecordEntity> readRows(List<Long> ids) {
		return records.selectList(lambdaQuery(SourceRecordEntity.class)
				.select(SourceRecordEntity::getId, SourceRecordEntity::getSliceId,
						SourceRecordEntity::getBusinessKey, SourceRecordEntity::getPayload)
				.in(SourceRecordEntity::getSliceId, ids));
	}

	private Long recordSliceId(IngestSliceEntity slice) {
		return slice.getRecordSliceId() == null ? slice.getId() : slice.getRecordSliceId();
	}

	private Row toRow(SourceRecordEntity record) {
		try {
			return new Row(record.getId(), mapper.readTree(record.getPayload()));
		}
		catch (JsonProcessingException ex) {
			throw new IllegalStateException("Invalid factor source JSON", ex);
		}
	}

	static BigDecimal number(Row row, String field) {
		if (row == null || !row.getPayload().path(field).isNumber()) {
			return null;
		}
		return row.getPayload().path(field).decimalValue();
	}

	@Value
	static class Row {
		long id;
		JsonNode payload;
	}

	@Value
	static class Bar {
		long id;
		BigDecimal open;
		BigDecimal high;
		BigDecimal low;
		BigDecimal close;
		BigDecimal previous;
		BigDecimal amount;
	}

	@Value
	static class Calendar {
		NavigableMap<LocalDate, Boolean> days;

		List<LocalDate> before(LocalDate date, int limit) {
			List<LocalDate> previous = new ArrayList<>();
			for (LocalDate day = date.minusDays(1); previous.size() < limit; day = day.minusDays(1)) {
				Boolean open = days.get(day);
				if (open == null) {
					break;
				}
				if (open) {
					previous.add(day);
				}
			}
			return previous;
		}

		LocalDate next(LocalDate date) {
			for (LocalDate day = date.plusDays(1); ; day = day.plusDays(1)) {
				Boolean open = days.get(day);
				if (open == null) {
					return null;
				}
				if (open) {
					return day;
				}
			}
		}

	}

}
