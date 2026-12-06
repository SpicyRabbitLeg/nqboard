package com.mx.nqboard.factor.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.factor.api.dto.DailyBacktestDTO;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import com.mx.nqboard.factor.api.entity.SnapshotEntity;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import com.mx.nqboard.factor.api.vo.BacktestFillVO;
import com.mx.nqboard.factor.api.vo.BacktestRunVO;
import com.mx.nqboard.factor.api.vo.RankItemVO;
import com.mx.nqboard.factor.api.vo.ResearchOptionsVO;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import com.mx.nqboard.factor.api.vo.SelectionRunVO;
import com.mx.nqboard.factor.service.FactorResearchService;
import com.mx.nqboard.factor.utils.FactorHash;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static com.mx.nqboard.factor.utils.FactorTime.SHANGHAI;

/**
 * @author SpicyRabbitLeg
 */
@Service
@RequiredArgsConstructor
public class FactorResearchServiceImpl implements FactorResearchService {

	private final FactorResearchStore store;
	private final FactorDailyDataStore data;
	private final ObjectMapper mapper;

	@Override
	public Page<SelectionRunVO> selections(Page<SelectionRunEntity> page, LocalDate targetDate) {
		return convert(store.selectionPage(page, targetDate), this::selectionVO);
	}

	@Override
	public SelectionRunVO selection(long id) {
		return selectionVO(store.selection(id));
	}

	@Override
	public Page<RankItemVO> ranking(Page<RankItemEntity> page, long id, String kind, String status, String sector) {
		if (!Set.of("STOCK", "SECTOR").contains(kind)) {
			throw new CheckedException("不支持的排名类型");
		}
		return convert(store.ranking(page, id, kind, status, sector), rank -> new RankItemVO(id(rank.getId()),
				rank.getKind(), rank.getObjectCode(), rank.getSectorCode(), rank.getSelectionStatus(), rank.getRankNo(),
				rank.getScore(), json(rank.getDetail())));
	}

	@Override
	public ResearchOptionsVO options() {
		SnapshotEntity first = data.edge(true);
		SnapshotEntity last = data.edge(false);
		return new ResearchOptionsVO(DailySelectionEngine.POOL, DailySelectionEngine.VERSION, ReplayPolicy.COST_MODEL,
				first == null ? null : first.getTradeDate(), last == null ? null : last.getTradeDate(),
				List.of(BacktestGroupEnum.values()));
	}

	@Override
	public RunIdVO submit(DailyBacktestDTO request, String caller) {
		LocalDateTime now = store.now();
		LocalDateTime cutoff = now;
		if (request.getCutoffAt() != null && !request.getCutoffAt().isBlank()) {
			try {
				cutoff = OffsetDateTime.parse(request.getCutoffAt()).atZoneSameInstant(SHANGHAI)
						.toLocalDateTime().truncatedTo(ChronoUnit.MILLIS);
			}
			catch (DateTimeParseException ex) {
				throw new CheckedException("冻结时间须使用含时区的 ISO 8601");
			}
			if (cutoff.isAfter(now)) throw new CheckedException("冻结时间不能晚于当前时间");
		}
		if (request.getStartDate().isBefore(DailySelectionEngine.FIRST_SELECTION_DATE) || request.getStartDate().isAfter(request.getEndDate())
				|| request.getEndDate().isAfter(cutoff.toLocalDate())) {
			throw new CheckedException("选股日期须在 2022-01-04 至今天之间，并且开始日期不得晚于结束日期");
		}
		if (request.getStrategyVersion() != null && !DailySelectionEngine.VERSION.equals(request.getStrategyVersion())) {
			throw new CheckedException("策略版本无效");
		}
		List<BacktestGroupEnum> groups = request.getGroups() == null
				? List.of(BacktestGroupEnum.CANDIDATE, BacktestGroupEnum.NEAR_MISS, BacktestGroupEnum.UNIVERSE_EQUAL)
				: request.getGroups().stream().distinct().sorted().toList();
		boolean replay = groups.stream().anyMatch(BacktestGroupEnum::usesMinutes) || ReplayPolicy.explicitlyRequested(request);
		String policy = replay ? mapper.valueToTree(ReplayPolicy.fromRequest(request)).toString() : null;
		BacktestRunEntity run = new BacktestRunEntity();
		run.setRequestKey(FactorHash.sha256("daily-backtest:" + caller + ":" + request.getRequestId()));
		run.setStatus("PENDING");
		run.setStartDate(request.getStartDate());
		run.setEndDate(request.getEndDate());
		run.setInitialCash(request.getInitialCash());
		run.setExperimentGroups(mapper.valueToTree(groups).toString());
		run.setStrategyVersion(DailySelectionEngine.VERSION);
		run.setCostModel(replay ? ReplayPolicy.COST_MODEL : DailyPortfolioBook.COST_MODEL);
		run.setCutoffAt(cutoff);
		run.setAttempt(0);
		run.setProgress(0);
		return new RunIdVO(Long.toString(store.submitBacktest(run, policy,
				request.getCutoffAt() != null && !request.getCutoffAt().isBlank())));
	}

	@Override
	public Page<BacktestRunVO> backtests(Page<BacktestRunEntity> page) {
		return convert(store.backtestPage(page), run -> backtestVO(run, false));
	}

	@Override
	public BacktestRunVO backtest(long id) {
		return backtestVO(store.backtest(id), true);
	}

	@Override
	public Page<BacktestFillVO> fills(Page<BacktestFillEntity> page, long id, String group, String stock) {
		return convert(store.fillPage(page, id, group, stock), row -> new BacktestFillVO(id(row.getId()), row.getRunGroup(),
				row.getStockCode(), row.getSignalDate(), row.getTradeDate(), row.getSide(), row.getReason(),
				row.getQuantity(), row.getPrice(), row.getFee(), row.getAdjustment(), id(row.getSnapshotId()),
				id(row.getBarRecordId()), json(row.getReplayTrace())));
	}

	private SelectionRunVO selectionVO(SelectionRunEntity run) {
		return new SelectionRunVO(id(run.getId()), id(run.getSnapshotId()), run.getStrategyVersion(), run.getTradeDate(),
				run.getTargetDate(), run.getStatus(), run.getGateStatus(), run.getSelectedCount(), json(run.getDetail()), run.getReason());
	}

	private BacktestRunVO backtestVO(BacktestRunEntity run, boolean detail) {
		return new BacktestRunVO(id(run.getId()), run.getStrategyVersion(), run.getCostModel(), run.getStartDate(),
				run.getEndDate(), run.getInitialCash(), json(run.getExperimentGroups()), run.getStatus(), run.getProgress(),
				run.getCutoffAt().atZone(SHANGHAI).toOffsetDateTime().toString(), detail ? json(run.getReport()) : null, run.getError());
	}

	private JsonNode json(String content) {
		try {
			return content == null ? null : mapper.readTree(content);
		}
		catch (JsonProcessingException ex) {
			throw new IllegalStateException("Invalid persisted factor result", ex);
		}
	}

	private static String id(Long id) {
		return id == null ? null : id.toString();
	}

	private static <S, V> Page<V> convert(Page<S> result, Function<S, V> convert) {
		Page<V> response = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
		response.setRecords(result.getRecords().stream().map(convert).toList());
		return response;
	}

}
