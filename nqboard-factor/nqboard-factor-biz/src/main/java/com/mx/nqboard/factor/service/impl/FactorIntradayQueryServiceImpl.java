package com.mx.nqboard.factor.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.factor.api.entity.FactorAgentJobEntity;
import com.mx.nqboard.factor.api.dto.IntradayQueryDTO;
import com.mx.nqboard.factor.api.dto.ScenarioCardQueryDTO;
import com.mx.nqboard.factor.api.entity.IntradayDayEntity;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.api.entity.ScenarioVersionEntity;
import com.mx.nqboard.factor.api.entity.SignalChangeEntity;
import com.mx.nqboard.factor.api.vo.IntradayDayVO;
import com.mx.nqboard.factor.api.vo.FactorAgentReviewVO;
import com.mx.nqboard.factor.api.vo.RuleSignalVO;
import com.mx.nqboard.factor.api.vo.ScenarioCardVO;
import com.mx.nqboard.factor.api.vo.ScenarioVersionVO;
import com.mx.nqboard.factor.api.vo.SignalChangeVO;
import com.mx.nqboard.factor.api.vo.SignalChangesVO;
import com.mx.nqboard.factor.mapper.RuleSignalMapper;
import com.mx.nqboard.factor.mapper.ScenarioCardMapper;
import com.mx.nqboard.factor.mapper.ScenarioVersionMapper;
import com.mx.nqboard.factor.mapper.SignalChangeMapper;
import com.mx.nqboard.factor.service.FactorIntradayQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;
import static com.mx.nqboard.factor.service.impl.FactorAgentContract.PREPARE;
import static com.mx.nqboard.factor.service.impl.FactorAgentContract.REVIEW;

/**
 * @author SpicyRabbitLeg
 */
@Service
@RequiredArgsConstructor
public class FactorIntradayQueryServiceImpl implements FactorIntradayQueryService {

	private final FactorIntradayStore store;
	private final ScenarioCardMapper cards;
	private final ScenarioVersionMapper versions;
	private final RuleSignalMapper signals;
	private final SignalChangeMapper changes;
	private final FactorAgentStore agent;
	private final FactorAgentContract contract;

	@Override
	public Page<ScenarioCardVO> cards(Page<ScenarioCardEntity> page, ScenarioCardQueryDTO query) {
		return select(page, cards, lambdaQuery(ScenarioCardEntity.class).select(ScenarioCardEntity::getId)
				.eq(query.getTargetDate() != null, ScenarioCardEntity::getTargetDate, query.getTargetDate())
				.eq(query.getSelectionRunId() != null, ScenarioCardEntity::getSelectionRunId, query.getSelectionRunId())
				.eq(StringUtils.hasText(query.getStockCode()), ScenarioCardEntity::getStockCode, query.getStockCode())
				.eq(StringUtils.hasText(query.getSectorCode()), ScenarioCardEntity::getSectorCode, query.getSectorCode())
				.eq(StringUtils.hasText(query.getStatus()), ScenarioCardEntity::getStatus, query.getStatus())
				.orderByDesc(ScenarioCardEntity::getId), ScenarioCardEntity::getId,
				rows -> rows.stream().map(card -> cardVO(card, List.of(), null)).toList());
	}

	@Override
	public ScenarioCardVO card(long id, Integer version) {
		ScenarioCardEntity card = cards.selectById(id);
		if (card == null) {
			throw new CheckedException("剧本不存在");
		}
		FactorAgentJobEntity preparation = agent.reviews(PREPARE, List.of(id)).get(id);
		List<ScenarioVersionVO> history = versions.selectList(lambdaQuery(ScenarioVersionEntity.class)
				.eq(ScenarioVersionEntity::getCardId, id).le(ScenarioVersionEntity::getVersionNo, card.getActiveVersion())
				.orderByAsc(ScenarioVersionEntity::getVersionNo)).stream()
				.map(row -> new ScenarioVersionVO(row.getVersionNo(), row.getStage(), row.getStatus(),
						timestamp(row.getCutoff()), store.json(row.getDetail()),
						preparation != null && preparation.getCardVersion().equals(row.getVersionNo())
								? reviewVO(preparation, true) : null)).toList();
		int requested = version == null ? card.getActiveVersion() : version;
		ScenarioVersionVO selected = history.stream().filter(row -> row.getVersion() == requested).findFirst()
				.orElseThrow(() -> new CheckedException("剧本版本不存在"));
		return cardVO(card, history, selected);
	}

	@Override
	public IntradayDayVO status(LocalDate date) {
		IntradayDayEntity day = store.day(date);
		return day == null ? new IntradayDayVO(date, "NOT_STARTED", null, null)
				: new IntradayDayVO(date, day.getStatus(), timestamp(day.getUpdatedAt()), store.json(day.getDetail()));
	}

	@Override
	public Page<RuleSignalVO> signals(Page<RuleSignalEntity> page, IntradayQueryDTO query) {
		return select(page, signals, lambdaQuery(RuleSignalEntity.class).select(RuleSignalEntity::getId)
				.eq(query.getTargetDate() != null, RuleSignalEntity::getTargetDate, query.getTargetDate())
				.eq(StringUtils.hasText(query.getStockCode()), RuleSignalEntity::getStockCode, query.getStockCode())
				.eq(StringUtils.hasText(query.getStatus()), RuleSignalEntity::getStatus, query.getStatus())
				.orderByDesc(RuleSignalEntity::getTriggerMinute, RuleSignalEntity::getId),
				RuleSignalEntity::getId, rows -> {
					var reviews = agent.reviews(REVIEW, rows.stream().map(RuleSignalEntity::getId).toList());
					return rows.stream().map(row -> signalVO(row, row.getStatus(), false, reviews.get(row.getId()))).toList();
				});
	}

	@Override
	public RuleSignalVO signal(long id) {
		RuleSignalEntity row = signals.selectById(id);
		if (row == null) {
			throw new CheckedException("规则事件不存在");
		}
		return signalVO(row, row.getStatus(), true, agent.reviews(REVIEW, List.of(id)).get(id));
	}

	@Override
	public SignalChangesVO changes(long afterCursor, int limit) {
		List<SignalChangeEntity> fetched = changes.selectPage(new Page<>(1, limit + 1L, false),
				lambdaQuery(SignalChangeEntity.class).gt(SignalChangeEntity::getId, afterCursor)
						.orderByAsc(SignalChangeEntity::getId)).getRecords();
		List<SignalChangeEntity> slice = fetched.subList(0, Math.min(limit, fetched.size()));
		if (slice.isEmpty()) {
			return new SignalChangesVO(List.of(), Long.toString(afterCursor), false);
		}
		Map<Long, RuleSignalEntity> rows = signals.selectByIds(slice.stream().map(SignalChangeEntity::getSignalId)
				.distinct().toList()).stream().collect(Collectors.toMap(RuleSignalEntity::getId, Function.identity()));
		var reviews = agent.reviews(REVIEW, rows.keySet());
		List<SignalChangeVO> items = slice.stream().map(change -> new SignalChangeVO(change.getId().toString(),
				change.getChangeType(), change.getStatus(), timestamp(change.getChangedAt()),
				signalVO(rows.get(change.getSignalId()), change.getStatus(), false, reviews.get(change.getSignalId())))).toList();
		return new SignalChangesVO(items, slice.get(slice.size() - 1).getId().toString(), fetched.size() > limit);
	}

	private ScenarioCardVO cardVO(ScenarioCardEntity row, List<ScenarioVersionVO> history, ScenarioVersionVO version) {
		return new ScenarioCardVO(row.getId().toString(), row.getSelectionRunId().toString(), row.getSnapshotId().toString(),
				row.getSelectionDate(), row.getTargetDate(), row.getStockCode(), row.getStockName(), row.getSectorCode(),
				row.getStatus(), row.getActiveVersion(), version == null ? null : store.json(row.getPlan()), history, version);
	}

	private RuleSignalVO signalVO(RuleSignalEntity row, String status, boolean detail, FactorAgentJobEntity review) {
		return new RuleSignalVO(row.getId().toString(), row.getCardId().toString(), row.getCardVersion(),
				row.getSelectionDate(), row.getTargetDate(), row.getStockCode(), row.getPattern(), status,
				timestamp(row.getTriggerMinute()), timestamp(row.getReceivedAt()), row.getReferencePrice(),
				detail ? store.json(row.getDetail()) : null,
				detail && row.getInvalidation() != null ? store.json(row.getInvalidation()) : null, reviewVO(review, detail));
	}

	private FactorAgentReviewVO reviewVO(FactorAgentJobEntity job, boolean detail) {
		if (job == null) {
			return null;
		}
		var result = detail && job.getResult() != null ? store.json(job.getResult()) : null;
		return new FactorAgentReviewVO(job.getId().toString(), job.getStatus(), job.getWorkflowRunId(),
				timestamp(job.getReturnedAt()), timestamp(job.getFinishedAt()), timestamp(job.getDeadline()), job.getErrorCode(),
				result, result == null ? null : contract.references(store.json(job.getRequest()), result),
				detail ? store.json(job.getDeployment()) : null);
	}

	private static OffsetDateTime timestamp(LocalDateTime value) {
		return value == null ? null : value.atZone(SHANGHAI).toOffsetDateTime();
	}

	private static <E, V> Page<V> select(Page<E> page, BaseMapper<E> mapper, LambdaQueryWrapper<E> query,
			Function<E, Long> id, Function<List<E>, List<V>> convert) {
		Page<E> idsPage = mapper.selectPage(new Page<>(Math.max(1, page.getCurrent()), Math.max(1, Math.min(100, page.getSize()))), query);
		Page<V> response = new Page<>(idsPage.getCurrent(), idsPage.getSize(), idsPage.getTotal());
		List<Long> ids = idsPage.getRecords().stream().map(id).toList();
		if (!ids.isEmpty()) {
			Map<Long, E> details = mapper.selectByIds(ids).stream().collect(Collectors.toMap(id, Function.identity()));
			response.setRecords(convert.apply(ids.stream().map(details::get).filter(Objects::nonNull).toList()));
		}
		return response;
	}

}
