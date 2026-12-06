package com.mx.nqboard.factor.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.entity.BacktestFillTraceEntity;
import com.mx.nqboard.factor.api.entity.BacktestPolicyEntity;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import com.mx.nqboard.factor.api.entity.SelectionTaskEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.mapper.BacktestFillMapper;
import com.mx.nqboard.factor.mapper.BacktestRunMapper;
import com.mx.nqboard.factor.mapper.BacktestFillTraceMapper;
import com.mx.nqboard.factor.mapper.BacktestPolicyMapper;
import com.mx.nqboard.factor.mapper.RankItemMapper;
import com.mx.nqboard.factor.mapper.SelectionRunMapper;
import com.mx.nqboard.factor.mapper.SelectionTaskMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;

/**
 * @author SpicyRabbitLeg
 */
@Repository
@RequiredArgsConstructor
public class FactorResearchStore {

	private static final String PENDING = "PENDING";
	private static final String RUNNING = "RUNNING";
	private static final String WAITING = "WAITING_DATA";
	private static final String READY = "READY";

	private final SelectionTaskMapper tasks;
	private final SelectionRunMapper selections;
	private final RankItemMapper ranks;
	private final BacktestRunMapper backtests;
	private final BacktestFillMapper fills;
	private final BacktestPolicyMapper policies;
	private final BacktestFillTraceMapper fillTraces;
	private final Clock factorClock;
	private final ObjectMapper mapper;

	public LocalDateTime now() {
		return LocalDateTime.ofInstant(factorClock.instant(), SHANGHAI).truncatedTo(ChronoUnit.MILLIS);
	}

	public SelectionTaskEntity claimSelection() {
		LocalDateTime time = now();
		LocalDateTime expired = time.minusMinutes(5);
		List<SelectionTaskEntity> candidates = tasks.selectList(Wrappers.lambdaQuery(SelectionTaskEntity.class)
				.and(q -> q.eq(SelectionTaskEntity::getStatus, PENDING)
						.or(w -> w.in(SelectionTaskEntity::getStatus, RUNNING, WAITING)
								.le(SelectionTaskEntity::getUpdateTime, expired)))
				.orderByAsc(SelectionTaskEntity::getId).last("LIMIT 10"));
		for (SelectionTaskEntity task : candidates) {
			if (tasks.update(Wrappers.lambdaUpdate(SelectionTaskEntity.class)
					.eq(SelectionTaskEntity::getId, task.getId()).eq(SelectionTaskEntity::getStatus, task.getStatus())
					.and(!PENDING.equals(task.getStatus()), w -> w.le(SelectionTaskEntity::getUpdateTime, expired))
					.set(SelectionTaskEntity::getStatus, RUNNING).set(SelectionTaskEntity::getUpdateTime, time)) == 1) {
				task.setUpdateTime(time);
				return task;
			}
		}
		return null;
	}

	@Transactional(rollbackFor = Exception.class)
	public void publish(SelectionTaskEntity task, SnapshotEntity snapshot, DailySelectionEngine.Result result,
						Map<String, String> inputIds) {
		if (!finishSelection(task, result.isReady() ? READY : WAITING)) {
			return;
		}
		SelectionRunEntity existing = selections.selectOne(Wrappers.lambdaQuery(SelectionRunEntity.class)
				.eq(SelectionRunEntity::getSnapshotId, snapshot.getId())
				.eq(SelectionRunEntity::getStrategyVersion, DailySelectionEngine.VERSION));
		if (existing != null && READY.equals(existing.getStatus())) {
			return;
		}
		SelectionRunEntity run = existing == null ? new SelectionRunEntity() : existing;
		run.setSnapshotId(snapshot.getId());
		run.setStrategyVersion(DailySelectionEngine.VERSION);
		run.setTradeDate(snapshot.getTradeDate());
		run.setTargetDate(snapshot.getTargetDate());
		run.setStatus(result.isReady() ? READY : WAITING);
		run.setGateStatus(result.getGate());
		run.setSelectedCount(result.getSelected().size());
		run.setReason(result.getReason());
		com.fasterxml.jackson.databind.node.ObjectNode detail = mapper.valueToTree(result.getDetail());
		detail.put("stockPool", DailySelectionEngine.POOL);
		detail.put("historyMode", "HISTORICAL_RECONSTRUCTION");
		detail.set("inputs", mapper.valueToTree(inputIds));
		run.setDetail(detail.toString());
		if (existing == null) {
			selections.insert(run);
		}
		else {
			selections.update(Wrappers.lambdaUpdate(SelectionRunEntity.class).eq(SelectionRunEntity::getId, run.getId())
					.set(SelectionRunEntity::getStatus, run.getStatus()).set(SelectionRunEntity::getGateStatus, run.getGateStatus())
					.set(SelectionRunEntity::getSelectedCount, run.getSelectedCount())
					.set(SelectionRunEntity::getReason, run.getReason()).set(SelectionRunEntity::getDetail, run.getDetail())
					.set(SelectionRunEntity::getUpdateTime, now()));
		}
		if (!result.getRanks().isEmpty()) {
			ranks.insert(result.getRanks().stream().map(rank -> rankEntity(run.getId(), rank)).toList(), 250);
		}
	}

	private RankItemEntity rankEntity(long runId, DailySelectionEngine.Rank rank) {
		RankItemEntity item = new RankItemEntity();
		item.setRunId(runId);
		item.setKind(rank.getKind());
		item.setObjectCode(rank.getCode());
		item.setSectorCode(rank.getSector());
		item.setSelectionStatus(rank.getStatus());
		item.setRankNo(rank.getNumber());
		item.setScore(rank.getScore());
		item.setDetail(mapper.valueToTree(rank.getDetail()).toString());
		return item;
	}

	public boolean finishSelection(SelectionTaskEntity task, String status) {
		return tasks.update(Wrappers.lambdaUpdate(SelectionTaskEntity.class)
				.eq(SelectionTaskEntity::getStatus, RUNNING).eq(SelectionTaskEntity::getId, task.getId())
				.eq(SelectionTaskEntity::getUpdateTime, task.getUpdateTime())
				.set(SelectionTaskEntity::getStatus, status).set(SelectionTaskEntity::getUpdateTime, now())) == 1;
	}

	@Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
	public long submitBacktest(BacktestRunEntity run, String policy, boolean explicitCutoff) {
		BacktestRunEntity old = findRequest(run.getRequestKey());
		if (old == null) {
			try {
				backtests.insert(run);
				if (policy != null) {
					BacktestPolicyEntity saved = new BacktestPolicyEntity();
					saved.setRunId(run.getId());
					saved.setDetail(policy);
					policies.insert(saved);
				}
				return run.getId();
			}
			catch (DuplicateKeyException ex) {
				old = findRequest(run.getRequestKey());
				if (old == null) {
					throw ex;
				}
			}
		}
		if (!old.getStartDate().equals(run.getStartDate()) || !old.getEndDate().equals(run.getEndDate())
				|| old.getInitialCash().compareTo(run.getInitialCash()) != 0
				|| !Objects.equals(old.getCostModel(), run.getCostModel())
				|| explicitCutoff && !old.getCutoffAt().equals(run.getCutoffAt())
				|| policy != null && !mapper.valueToTree(ReplayPolicy.stored(json(policy)))
						.equals(mapper.valueToTree(replayPolicy(old.getId())))
				|| !old.getExperimentGroups().replace(" ", "").equals(run.getExperimentGroups())) {
			throw new CheckedException("同一 requestId 已用于其他回测参数");
		}
		return old.getId();
	}

	public ReplayPolicy replayPolicy(long runId) {
		BacktestPolicyEntity row = policies.selectOne(Wrappers.lambdaQuery(BacktestPolicyEntity.class)
				.eq(BacktestPolicyEntity::getRunId, runId));
		if (row == null) throw new CheckedException("缺少冻结的组合回放参数");
		return ReplayPolicy.stored(json(row.getDetail()));
	}

	private com.fasterxml.jackson.databind.JsonNode json(String value) {
		try {
			return mapper.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
					.readTree(value);
		}
		catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
			throw new IllegalStateException("Invalid frozen backtest policy", ex);
		}
	}

	private BacktestRunEntity findRequest(String key) {
		return backtests.selectOne(Wrappers.lambdaQuery(BacktestRunEntity.class)
				.eq(BacktestRunEntity::getRequestKey, key));
	}

	public BacktestRunEntity claimBacktest() {
		LocalDateTime time = now();
		List<BacktestRunEntity> queue = backtests.selectList(Wrappers.lambdaQuery(BacktestRunEntity.class)
				.and(q -> q.eq(BacktestRunEntity::getStatus, PENDING).or(w -> w.eq(BacktestRunEntity::getStatus, RUNNING)
						.le(BacktestRunEntity::getLeaseUntil, time))).orderByAsc(BacktestRunEntity::getId).last("LIMIT 10"));
		for (BacktestRunEntity run : queue) {
			int next = run.getAttempt() + 1;
			if (backtests.update(Wrappers.lambdaUpdate(BacktestRunEntity.class)
					.eq(BacktestRunEntity::getId, run.getId()).eq(BacktestRunEntity::getAttempt, run.getAttempt())
					.eq(BacktestRunEntity::getStatus, run.getStatus())
					.le(RUNNING.equals(run.getStatus()), BacktestRunEntity::getLeaseUntil, time)
					.set(BacktestRunEntity::getStatus, RUNNING).set(BacktestRunEntity::getAttempt, next)
					.set(BacktestRunEntity::getProgress, 0).set(BacktestRunEntity::getLeaseUntil, time.plusMinutes(5))
					.set(BacktestRunEntity::getUpdateTime, time)) == 1) {
				run.setAttempt(next);
				return run;
			}
		}
		return null;
	}

	@Transactional(rollbackFor = Exception.class)
	public void progress(BacktestRunEntity run, List<BacktestFillEntity> events, int percent) {
		LocalDateTime time = now();
		if (backtests.update(owned(run, time).set(BacktestRunEntity::getProgress, percent)
				.set(BacktestRunEntity::getLeaseUntil, time.plusMinutes(5)).set(BacktestRunEntity::getUpdateTime, time)) != 1) {
			throw new LeaseLostException();
		}
		if (!events.isEmpty()) {
			fills.insert(events, 250);
			List<BacktestFillTraceEntity> traces = events.stream().filter(row -> row.getReplayTrace() != null).map(row -> {
				BacktestFillTraceEntity trace = new BacktestFillTraceEntity();
				trace.setFillId(row.getId());
				trace.setDetail(row.getReplayTrace());
				return trace;
			}).toList();
			if (!traces.isEmpty()) fillTraces.insert(traces, 250);
		}
	}

	public boolean finishBacktest(BacktestRunEntity run, String status, String report, String error) {
		LocalDateTime time = now();
		return backtests.update(owned(run, time).set(BacktestRunEntity::getStatus, status).set(BacktestRunEntity::getProgress, 100)
				.set(BacktestRunEntity::getReport, report).set(BacktestRunEntity::getError, error)
				.set(BacktestRunEntity::getLeaseUntil, null).set(BacktestRunEntity::getUpdateTime, time)) == 1;
	}

	private com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BacktestRunEntity> owned(
			BacktestRunEntity run, LocalDateTime time) {
		return Wrappers.lambdaUpdate(BacktestRunEntity.class).eq(BacktestRunEntity::getId, run.getId())
				.eq(BacktestRunEntity::getAttempt, run.getAttempt()).eq(BacktestRunEntity::getStatus, RUNNING)
				.gt(BacktestRunEntity::getLeaseUntil, time);
	}

	public SelectionRunEntity selection(long id) {
		SelectionRunEntity entity = selections.selectById(id);
		if (entity == null) throw new CheckedException("选股运行不存在");
		return entity;
	}

	public BacktestRunEntity backtest(long id) {
		BacktestRunEntity entity = backtests.selectById(id);
		if (entity == null) throw new CheckedException("回测运行不存在");
		return entity;
	}

	public Page<SelectionRunEntity> selectionPage(Page<SelectionRunEntity> page, LocalDate targetDate) {
		var condition = Wrappers.lambdaQuery(SelectionRunEntity.class).select(SelectionRunEntity::getId)
				.eq(targetDate != null, SelectionRunEntity::getTargetDate, targetDate);
		if (page.orders().isEmpty()) condition.orderByDesc(SelectionRunEntity::getTargetDate, SelectionRunEntity::getId);
		return page(page, condition, selections, SelectionRunEntity::getId, Set.of("id", "target_date", "trade_date"));
	}

	public Page<RankItemEntity> ranking(Page<RankItemEntity> page, long id, String kind, String status, String sector) {
		selection(id);
		var condition = Wrappers.lambdaQuery(RankItemEntity.class).select(RankItemEntity::getId)
				.eq(RankItemEntity::getRunId, id).eq(RankItemEntity::getKind, kind)
				.eq(status != null && !status.isBlank(), RankItemEntity::getSelectionStatus, status)
				.eq(sector != null && !sector.isBlank(), RankItemEntity::getSectorCode, sector);
		if (page.orders().isEmpty()) condition.orderByAsc(RankItemEntity::getRankNo, RankItemEntity::getId);
		return page(page, condition, ranks, RankItemEntity::getId, Set.of("id", "rank_no", "score", "object_code"));
	}

	public Page<BacktestRunEntity> backtestPage(Page<BacktestRunEntity> page) {
		var condition = Wrappers.lambdaQuery(BacktestRunEntity.class).select(BacktestRunEntity::getId);
		if (page.orders().isEmpty()) condition.orderByDesc(BacktestRunEntity::getId);
		return page(page, condition, backtests, BacktestRunEntity::getId, Set.of("id", "start_date", "end_date"));
	}

	public Page<BacktestFillEntity> fillPage(Page<BacktestFillEntity> page, long id, String group, String stock) {
		BacktestRunEntity run = backtest(id);
		var condition = Wrappers.lambdaQuery(BacktestFillEntity.class).select(BacktestFillEntity::getId)
				.eq(BacktestFillEntity::getRunId, id).eq(BacktestFillEntity::getAttempt, READY.equals(run.getStatus()) ? run.getAttempt() : -1)
				.eq(group != null && !group.isBlank(), BacktestFillEntity::getRunGroup, group)
				.eq(stock != null && !stock.isBlank(), BacktestFillEntity::getStockCode, stock);
		if (page.orders().isEmpty()) condition.orderByDesc(BacktestFillEntity::getId);
		Page<BacktestFillEntity> result = page(page, condition, fills, BacktestFillEntity::getId,
				Set.of("id", "trade_date", "stock_code", "run_group"));
		if (ReplayPolicy.COST_MODEL.equals(run.getCostModel()) && !result.getRecords().isEmpty()) {
			Map<Long, String> traces = fillTraces.selectList(Wrappers.lambdaQuery(BacktestFillTraceEntity.class)
					.in(BacktestFillTraceEntity::getFillId, result.getRecords().stream().map(BacktestFillEntity::getId).toList()))
					.stream().collect(Collectors.toMap(BacktestFillTraceEntity::getFillId, BacktestFillTraceEntity::getDetail));
			result.getRecords().forEach(row -> row.setReplayTrace(traces.get(row.getId())));
		}
		return result;
	}

	private <T> Page<T> page(Page<T> page, LambdaQueryWrapper<T> condition, BaseMapper<T> source,
							 Function<T, Long> id, Set<String> sortable) {
		if (page.getCurrent() < 1 || page.getSize() < 1 || page.getSize() > 200) {
			throw new CheckedException("分页范围无效");
		}
		if (page.orders().stream().anyMatch(order -> !sortable.contains(order.getColumn()))) {
			throw new CheckedException("不支持的排序字段");
		}
		if (!page.orders().isEmpty() && page.orders().stream().noneMatch(order -> "id".equals(order.getColumn()))) {
			page.addOrder(com.baomidou.mybatisplus.core.metadata.OrderItem.desc("id"));
		}
		source.selectPage(page, condition);
		List<Long> ids = page.getRecords().stream().map(id).toList();
		if (!ids.isEmpty()) {
			Map<Long, T> byId = source.selectByIds(ids).stream().collect(Collectors.toMap(id, Function.identity()));
			page.setRecords(ids.stream().map(byId::get).filter(Objects::nonNull).toList());
		}
		return page;
	}

	static class LeaseLostException extends RuntimeException {
	}

}
