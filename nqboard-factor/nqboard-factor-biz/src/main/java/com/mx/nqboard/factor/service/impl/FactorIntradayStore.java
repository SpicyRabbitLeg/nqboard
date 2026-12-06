package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.factor.api.entity.IntradayDayEntity;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.IntradayNoticeEntity;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.api.entity.ScenarioVersionEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import com.mx.nqboard.factor.mapper.IntradayDayMapper;
import com.mx.nqboard.factor.mapper.IntradayMinuteMapper;
import com.mx.nqboard.factor.mapper.IntradayNoticeMapper;
import com.mx.nqboard.factor.mapper.RankItemMapper;
import com.mx.nqboard.factor.mapper.RuleSignalMapper;
import com.mx.nqboard.factor.mapper.ScenarioCardMapper;
import com.mx.nqboard.factor.mapper.ScenarioVersionMapper;
import com.mx.nqboard.factor.mapper.SelectionRunMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaUpdate;

/**
 * @author SpicyRabbitLeg
 */
@Repository
@RequiredArgsConstructor
public class FactorIntradayStore {

	private static final long LEASE_SECONDS = 120;
	private final SelectionRunMapper runs;
	private final RankItemMapper ranks;
	private final IntradayDayMapper days;
	private final IntradayNoticeMapper notices;
	private final IntradayMinuteMapper minutes;
	private final ScenarioCardMapper cards;
	private final ScenarioVersionMapper versions;
	private final RuleSignalMapper signals;
	private final FactorSignalFeed feed;
	private final FactorAgentStore agent;
	private final ObjectMapper mapper;
	private final FactorResearchStore clock;

	public String claim(LocalDate target) {
		LocalDateTime now = clock.now();
		String token = UUID.randomUUID().toString();
		try {
			IntradayDayEntity day = new IntradayDayEntity();
			day.setTargetDate(target);
			day.setStatus("STARTING");
			day.setDetail("{}");
			day.setUpdatedAt(now);
			day.setLeaseToken(token);
			day.setLeaseUntil(now.plusSeconds(LEASE_SECONDS));
			days.insert(day);
			return token;
		}
		catch (DuplicateKeyException ex) {
			return days.update(lambdaUpdate(IntradayDayEntity.class).eq(IntradayDayEntity::getTargetDate, target)
					.and(q -> q.isNull(IntradayDayEntity::getLeaseUntil).or().le(IntradayDayEntity::getLeaseUntil, now))
					.set(IntradayDayEntity::getLeaseToken, token)
					.set(IntradayDayEntity::getLeaseUntil, now.plusSeconds(LEASE_SECONDS))) == 1 ? token : null;
		}
	}

	public void renew(LocalDate target, String token) {
		LocalDateTime now = clock.now();
		if (days.update(lambdaUpdate(IntradayDayEntity.class).eq(IntradayDayEntity::getTargetDate, target)
				.eq(IntradayDayEntity::getLeaseToken, token).gt(IntradayDayEntity::getLeaseUntil, now)
				.set(IntradayDayEntity::getLeaseUntil, now.plusSeconds(LEASE_SECONDS))) != 1) {
			throw new IllegalStateException("Intraday day lease expired");
		}
	}

	public void release(LocalDate target, String token) {
		days.update(lambdaUpdate(IntradayDayEntity.class).eq(IntradayDayEntity::getTargetDate, target)
				.eq(IntradayDayEntity::getLeaseToken, token).set(IntradayDayEntity::getLeaseUntil, null)
				.set(IntradayDayEntity::getLeaseToken, null));
	}

	public IntradayDayEntity day(LocalDate date) {
		return days.selectOne(lambdaQuery(IntradayDayEntity.class).eq(IntradayDayEntity::getTargetDate, date));
	}

	public void status(LocalDate date, String token, String status, JsonNode detail) {
		days.update(lambdaUpdate(IntradayDayEntity.class).eq(IntradayDayEntity::getTargetDate, date)
				.eq(IntradayDayEntity::getLeaseToken, token).gt(IntradayDayEntity::getLeaseUntil, clock.now())
				.set(IntradayDayEntity::getStatus, status).set(IntradayDayEntity::getDetail, detail.toString())
				.set(IntradayDayEntity::getUpdatedAt, clock.now()));
	}

	public SelectionRunEntity readyRun(LocalDate date) {
		return runs.selectOne(lambdaQuery(SelectionRunEntity.class).eq(SelectionRunEntity::getTargetDate, date)
				.eq(SelectionRunEntity::getStatus, "READY").eq(SelectionRunEntity::getStrategyVersion, DailySelectionEngine.VERSION)
				.orderByDesc(SelectionRunEntity::getId).last("LIMIT 1"));
	}

	public SelectionRunEntity run(long id) {
		return runs.selectById(id);
	}

	public List<RankItemEntity> ranking(long runId) {
		return ranks.selectList(lambdaQuery(RankItemEntity.class).eq(RankItemEntity::getRunId, runId)
				.eq(RankItemEntity::getKind, "STOCK").orderByAsc(RankItemEntity::getRankNo));
	}

	public List<ScenarioCardEntity> cards(LocalDate date) {
		return cards.selectList(lambdaQuery(ScenarioCardEntity.class).eq(ScenarioCardEntity::getTargetDate, date)
				.orderByAsc(ScenarioCardEntity::getId));
	}

	public ScenarioVersionEntity active(ScenarioCardEntity card) {
		return versions.selectOne(lambdaQuery(ScenarioVersionEntity.class).eq(ScenarioVersionEntity::getCardId, card.getId())
				.eq(ScenarioVersionEntity::getVersionNo, card.getActiveVersion()));
	}

	@Transactional(rollbackFor = Exception.class)
	public void create(String token, ScenarioCardEntity card, LocalDateTime cutoff, JsonNode detail) {
		renew(card.getTargetDate(), token);
		card.setActiveVersion(1);
		card.setStatus("AWAITING_AUCTION");
		cards.insert(card);
		append(card, "PREOPEN", cutoff, detail);
		agent.prepare(card, cutoff, detail);
	}

	@Transactional(rollbackFor = Exception.class)
	public void transition(String token, ScenarioCardEntity card, String stage, String status,
			LocalDateTime cutoff, JsonNode detail) {
		renew(card.getTargetDate(), token);
		nextVersion(card, stage, status, cutoff, detail);
	}

	@Transactional(rollbackFor = Exception.class)
	public void trigger(String token, ScenarioCardEntity card, IntradayVwapRule.Result result, JsonNode evidence) {
		LocalDateTime received = clock.now();
		if (!IntradayVwapRule.publishable(result.getMinute(), received)) {
			return;
		}
		renew(card.getTargetDate(), token);
		if (signals.exists(lambdaQuery(RuleSignalEntity.class).eq(RuleSignalEntity::getCardId, card.getId())
				.eq(RuleSignalEntity::getPattern, IntradayVwapRule.PATTERN))) {
			return;
		}

		RuleSignalEntity signal = new RuleSignalEntity();
		signal.setCardId(card.getId());
		signal.setCardVersion(card.getActiveVersion());
		signal.setSelectionDate(card.getSelectionDate());
		signal.setTargetDate(card.getTargetDate());
		signal.setStockCode(card.getStockCode());
		signal.setPattern(IntradayVwapRule.PATTERN);
		signal.setStatus("RULE_TRIGGERED");
		signal.setTriggerMinute(result.getMinute());
		signal.setReceivedAt(received);
		signal.setReferencePrice(result.getPrice());
		signal.setDetail(evidence.toString());
		signals.insert(signal);

		feed.append(signal.getId(), signal.getStatus(), "CREATED", received);
		nextVersion(card, "INTRADAY", "TRIGGERED", received, evidence);
		agent.review(signal, evidence);
	}

	@Transactional(rollbackFor = Exception.class)
	public void invalidate(String token, ScenarioCardEntity card, LocalDateTime cutoff, JsonNode invalidation,
			JsonNode archive) {
		renew(card.getTargetDate(), token);
		RuleSignalEntity signal = signals.selectOne(lambdaQuery(RuleSignalEntity.class)
				.eq(RuleSignalEntity::getCardId, card.getId()).eq(RuleSignalEntity::getPattern, IntradayVwapRule.PATTERN));
		if (signal == null || signals.update(lambdaUpdate(RuleSignalEntity.class).eq(RuleSignalEntity::getId, signal.getId())
				.eq(RuleSignalEntity::getStatus, "RULE_TRIGGERED").set(RuleSignalEntity::getStatus, "RULE_INVALIDATED")
				.set(RuleSignalEntity::getInvalidation, invalidation.toString())) != 1) {
			return;
		}
		feed.append(signal.getId(), "RULE_INVALIDATED", "INVALIDATED", cutoff);
		nextVersion(card, "INTRADAY", "INVALIDATED", cutoff, archive);
	}

	private void nextVersion(ScenarioCardEntity card, String stage, String status, LocalDateTime cutoff, JsonNode detail) {
		int next = card.getActiveVersion() + 1;
		if (cards.update(lambdaUpdate(ScenarioCardEntity.class).eq(ScenarioCardEntity::getId, card.getId())
				.eq(ScenarioCardEntity::getActiveVersion, card.getActiveVersion()).set(ScenarioCardEntity::getActiveVersion, next)
				.set(ScenarioCardEntity::getStatus, status)) != 1) {
			throw new IllegalStateException("Intraday card version changed");
		}
		card.setActiveVersion(next);
		card.setStatus(status);
		append(card, stage, cutoff, detail);
	}

	private void append(ScenarioCardEntity card, String stage, LocalDateTime cutoff, JsonNode detail) {
		ScenarioVersionEntity version = new ScenarioVersionEntity();
		version.setCardId(card.getId());
		version.setVersionNo(card.getActiveVersion());
		version.setStatus(card.getStatus());
		version.setStage(stage);
		version.setCutoff(cutoff);
		version.setDetail(detail.toString());
		versions.insert(version);
	}

	public void saveNotices(List<IntradayNoticeEntity> rows) {
		if (rows.isEmpty()) {
			return;
		}
		Set<String> existing = notices.selectList(lambdaQuery(IntradayNoticeEntity.class)
				.select(IntradayNoticeEntity::getNoticeKey).in(IntradayNoticeEntity::getNoticeKey,
						rows.stream().map(IntradayNoticeEntity::getNoticeKey).toList()))
				.stream().map(IntradayNoticeEntity::getNoticeKey).collect(Collectors.toCollection(HashSet::new));
		for (IntradayNoticeEntity row : rows) {
			if (existing.add(row.getNoticeKey())) {
				insertNotice(row);
			}
		}
	}

	private void insertNotice(IntradayNoticeEntity row) {
		try {
			notices.insert(row);
		}
		catch (DuplicateKeyException ex) {
			// An earlier capture of the same notice retains its original visibility time.
		}
	}

	public List<IntradayNoticeEntity> evidence(ScenarioCardEntity card, LocalDateTime cutoff) {
		return notices.selectList(lambdaQuery(IntradayNoticeEntity.class)
				.eq(IntradayNoticeEntity::getStockCode, card.getStockCode())
				.between(IntradayNoticeEntity::getAnnDate, card.getSelectionDate(), card.getTargetDate())
				.le(IntradayNoticeEntity::getAvailableAt, cutoff)
				.and(q -> q.isNull(IntradayNoticeEntity::getEventAt).or().le(IntradayNoticeEntity::getEventAt, cutoff))
				.orderByDesc(IntradayNoticeEntity::getAvailableAt, IntradayNoticeEntity::getId));
	}

	@Transactional(rollbackFor = Exception.class)
	public void saveMinutes(LocalDate date, String token, List<IntradayMinuteEntity> rows) {
		if (rows.isEmpty()) {
			return;
		}
		renew(date, token);
		Set<String> existing = minutes.selectList(lambdaQuery(IntradayMinuteEntity.class)
				.select(IntradayMinuteEntity::getContentHash).in(IntradayMinuteEntity::getContentHash,
						rows.stream().map(IntradayMinuteEntity::getContentHash).toList()))
				.stream().map(IntradayMinuteEntity::getContentHash).collect(Collectors.toCollection(HashSet::new));
		List<IntradayMinuteEntity> newRows = rows.stream().filter(row -> existing.add(row.getContentHash())).toList();
		if (!newRows.isEmpty()) {
			minutes.insert(newRows, 250);
		}
	}

	public Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> observations(LocalDate date,
			Collection<String> codes, LocalDateTime cutoff) {
		return observations(date.atTime(IntradayVwapRule.FIRST), codes, cutoff);
	}

	public Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> observations(LocalDateTime start,
			Collection<String> codes, LocalDateTime cutoff) {
		Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> result = new HashMap<>();
		if (codes.isEmpty()) {
			return result;
		}
		minutes.selectList(lambdaQuery(IntradayMinuteEntity.class).in(IntradayMinuteEntity::getStockCode, codes)
				.between(IntradayMinuteEntity::getMinuteEnd, start, cutoff)
				.le(IntradayMinuteEntity::getAvailableAt, cutoff)).stream()
				.filter(row -> !row.getAvailableAt().isAfter(row.getMinuteEnd().plusSeconds(IntradayVwapRule.GRACE_SECONDS)))
				.sorted(Comparator.comparing(IntradayMinuteEntity::getAvailableAt).thenComparing(IntradayMinuteEntity::getId))
				.forEach(row -> result.computeIfAbsent(row.getMinuteEnd(), ignored -> new HashMap<>()).putIfAbsent(
						row.getStockCode(), new IntradayVwapRule.Quote(row.getId().toString(), row.getHighPrice(),
								row.getLowPrice(), row.getClosePrice(), row.getVolume(), row.getAmount())));
		return result;
	}

	public Set<String> missingMinutes(LocalDate date, LocalDateTime end, int expected, Set<String> codes) {
		if (codes.isEmpty()) {
			return Set.of();
		}
		Map<String, Set<LocalDateTime>> byCode = new HashMap<>();
		minutes.selectList(lambdaQuery(IntradayMinuteEntity.class)
				.select(IntradayMinuteEntity::getStockCode, IntradayMinuteEntity::getMinuteEnd)
				.in(IntradayMinuteEntity::getStockCode, codes)
				.between(IntradayMinuteEntity::getMinuteEnd, date.atTime(IntradayVwapRule.FIRST), end))
				.forEach(row -> byCode.computeIfAbsent(row.getStockCode(), ignored -> new HashSet<>()).add(row.getMinuteEnd()));
		return codes.stream().filter(code -> byCode.getOrDefault(code, Set.of()).size() < expected).collect(Collectors.toSet());
	}

	public JsonNode json(String json) {
		try {
			return mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(json);
		}
		catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
			throw new IllegalStateException("Invalid persisted intraday JSON", ex);
		}
	}

}
