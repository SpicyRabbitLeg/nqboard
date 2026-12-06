package com.mx.nqboard.factor.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.mx.nqboard.factor.api.entity.FactorAgentAttemptEntity;
import com.mx.nqboard.factor.api.entity.FactorAgentJobEntity;
import com.mx.nqboard.factor.api.entity.IntradayDayEntity;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.config.FactorAgentProperties;
import com.mx.nqboard.factor.mapper.FactorAgentAttemptMapper;
import com.mx.nqboard.factor.mapper.FactorAgentJobMapper;
import com.mx.nqboard.factor.mapper.IntradayDayMapper;
import com.mx.nqboard.factor.mapper.RuleSignalMapper;
import com.mx.nqboard.factor.mapper.ScenarioCardMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaUpdate;
import static com.mx.nqboard.factor.service.impl.FactorAgentContract.PREPARE;
import static com.mx.nqboard.factor.service.impl.FactorAgentContract.REVIEW;

/**
 * @author SpicyRabbitLeg
 */
@Repository
@RequiredArgsConstructor
public class FactorAgentStore {

	static final String QUEUED = "QUEUED";
	static final String RUNNING = "RUNNING";
	static final String RECHECK = "RECHECK";
	static final String COMPLETED = "COMPLETED";
	static final String CONFIRMED = "CONFIRMED";
	static final String EXPIRED = "EXPIRED";
	static final String FAILED = "FAILED";
	static final String WAIT_FOR_BAR = "WAIT_FOR_BAR";

	private final FactorAgentJobMapper jobs;
	private final FactorAgentAttemptMapper attempts;
	private final RuleSignalMapper signals;
	private final ScenarioCardMapper cards;
	private final IntradayDayMapper days;
	private final FactorSignalFeed feed;
	private final FactorResearchStore clock;
	private final FactorAgentContract contract;
	private final FactorAgentProperties properties;

	@Transactional(propagation = Propagation.MANDATORY)
	public void prepare(ScenarioCardEntity card, LocalDateTime cutoff, JsonNode detail) {
		if (properties.isEnabled()) {
			LocalDateTime scheduled = card.getTargetDate().atTime(8, 30);
			LocalDateTime visible = cutoff.isAfter(scheduled) ? scheduled : cutoff;
			enqueue(PREPARE, card.getId(), card.getActiveVersion(), card.getTargetDate(), card.getTargetDate().atTime(9, 30),
					contract.prepare(card, visible, detail));
		}
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void review(RuleSignalEntity signal, JsonNode evidence) {
		if (properties.isEnabled()) {
			LocalDateTime close = signal.getTargetDate().atTime(signal.getTriggerMinute().toLocalTime()
					.isAfter(IntradayVwapRule.MORNING_END) ? IntradayVwapRule.LAST
					: IntradayVwapRule.MORNING_END.plusSeconds(IntradayVwapRule.GRACE_SECONDS));
			LocalDateTime ttl = signal.getReceivedAt().plusSeconds(properties.getReviewTtlSeconds());
			LocalDateTime deadline = ttl.isBefore(close) ? ttl : close;
			enqueue(REVIEW, signal.getId(), signal.getCardVersion(), signal.getTargetDate(), deadline,
					contract.review(signal, evidence, deadline));
		}
	}

	private void enqueue(String task, long target, int version, LocalDate date, LocalDateTime deadline, JsonNode request) {
		FactorAgentJobEntity job = new FactorAgentJobEntity();
		job.setTask(task);
		job.setTargetId(target);
		job.setCardVersion(version);
		job.setTargetDate(date);
		job.setStatus(QUEUED);
		job.setRequest(request.toString());
		job.setDeployment(contract.deployment(properties).toString());
		job.setDeadline(deadline);
		job.setAvailableAt(clock.now());
		job.setAttemptCount(0);
		jobs.insert(job);
	}

	public Map<Long, FactorAgentJobEntity> reviews(String task, Collection<Long> targets) {
		if (targets.isEmpty()) {
			return Map.of();
		}
		return jobs.selectList(lambdaQuery(FactorAgentJobEntity.class).eq(FactorAgentJobEntity::getTask, task)
				.in(FactorAgentJobEntity::getTargetId, targets).orderByDesc(FactorAgentJobEntity::getId))
				.stream().collect(Collectors.toMap(FactorAgentJobEntity::getTargetId, Function.identity(), (newer, older) -> newer));
	}

	@Transactional(rollbackFor = Exception.class)
	public FactorAgentJobEntity claim(String task) {
		LocalDateTime now = clock.now();
		FactorAgentJobEntity job = jobs.selectOne(lambdaQuery(FactorAgentJobEntity.class)
				.eq(FactorAgentJobEntity::getTask, task)
				.and(q -> q.eq(FactorAgentJobEntity::getStatus, QUEUED).le(FactorAgentJobEntity::getAvailableAt, now)
						.or(w -> w.eq(FactorAgentJobEntity::getStatus, RUNNING).le(FactorAgentJobEntity::getLeaseUntil, now)))
				.orderByAsc(FactorAgentJobEntity::getAvailableAt, FactorAgentJobEntity::getId).last("LIMIT 1 FOR UPDATE"));
		if (job == null) {
			return null;
		}
		if (RUNNING.equals(job.getStatus())) {
			closeAttempt(job, now, "ABANDONED", "LEASE_EXPIRED", null, null);
		}
		if (!now.isBefore(job.getDeadline())) {
			complete(job, EXPIRED, "REVIEW_DEADLINE", now);
			return null;
		}
		if (job.getAttemptCount() >= properties.getMaxAttempts()) {
			complete(job, FAILED, "LEASE_EXPIRED", now);
			return null;
		}
		if (!contract.deployment(properties).equals(contract.parse(job.getDeployment()))) {
			complete(job, FAILED, "DEPLOYMENT_CHANGED", now);
			return null;
		}
		job.setLeaseToken(UUID.randomUUID().toString());
		job.setLeaseUntil(now.plusSeconds(properties.getRequestTimeoutSeconds() + 10L));
		job.setAttemptCount(job.getAttemptCount() + 1);
		job.setStatus(RUNNING);
		jobs.updateById(job);

		FactorAgentAttemptEntity attempt = new FactorAgentAttemptEntity();
		attempt.setJobId(job.getId());
		attempt.setAttemptNo(job.getAttemptCount());
		attempt.setStartedAt(now);
		attempt.setStatus(RUNNING);
		attempts.insert(attempt);
		return job;
	}

	@Transactional(rollbackFor = Exception.class)
	public void capture(FactorAgentJobEntity claimed, FactorDifyClient.Response reply, JsonNode result,
			String error, LocalDateTime receivedAt) {
		FactorAgentJobEntity job = lockJob(claimed.getId());
		if (job == null || !RUNNING.equals(job.getStatus())
				|| !Objects.equals(claimed.getLeaseToken(), job.getLeaseToken())) {
			return;
		}
		closeAttempt(job, receivedAt, error == null ? "RETURNED" : "FAILED", error, reply.getRunId(), contract.archive(reply.getOutput()));
		LocalDateTime now = clock.now();
		jobs.update(update(job).set(FactorAgentJobEntity::getReturnedAt, receivedAt)
				.set(FactorAgentJobEntity::getWorkflowRunId, reply.getRunId())
				.set(FactorAgentJobEntity::getResult, result == null ? null : result.toString()));
		if (!now.isBefore(job.getDeadline())) {
			complete(job, EXPIRED, error == null ? "REVIEW_DEADLINE" : error, now);
			return;
		}
		if (error != null) {
			LocalDateTime retry = now.plusSeconds(1L << job.getAttemptCount());
			if (reply.isRetryable() && job.getAttemptCount() < properties.getMaxAttempts() && retry.plusSeconds(1).isBefore(job.getDeadline())) {
				jobs.update(clearLease(update(job)).set(FactorAgentJobEntity::getStatus, QUEUED)
						.set(FactorAgentJobEntity::getAvailableAt, retry).set(FactorAgentJobEntity::getErrorCode, error));
			}
			else {
				complete(job, FAILED, error, now);
			}
			return;
		}
		if (PREPARE.equals(job.getTask())) {
			complete(job, COMPLETED, null, now);
			return;
		}
		String decision = result.path("decision").asText();
		if ("CONFIRM".equals(decision)) {
			jobs.update(clearLease(update(job)).set(FactorAgentJobEntity::getStatus, RECHECK)
					.set(FactorAgentJobEntity::getAvailableAt, now).set(FactorAgentJobEntity::getErrorCode, null));
		}
		else {
			complete(job, decision, null, now);
		}
	}

	@Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
	public void verifyNext(ReviewValidator validator) {
		LocalDateTime now = clock.now();
		FactorAgentJobEntity candidate = jobs.selectOne(lambdaQuery(FactorAgentJobEntity.class)
				.eq(FactorAgentJobEntity::getTask, REVIEW).eq(FactorAgentJobEntity::getStatus, RECHECK)
				.le(FactorAgentJobEntity::getAvailableAt, now)
				.orderByAsc(FactorAgentJobEntity::getAvailableAt, FactorAgentJobEntity::getId).last("LIMIT 1"));
		if (candidate == null) {
			return;
		}
		// The minute collector and invalidator already hold this same day lock for writes.
		days.selectOne(lambdaQuery(IntradayDayEntity.class).select(IntradayDayEntity::getId)
				.eq(IntradayDayEntity::getTargetDate, candidate.getTargetDate()).last("FOR UPDATE"));
		FactorAgentJobEntity job = lockJob(candidate.getId());
		now = clock.now();
		if (job == null || !RECHECK.equals(job.getStatus()) || job.getAvailableAt().isAfter(now)) {
			return;
		}
		RuleSignalEntity signal = signals.selectOne(lambdaQuery(RuleSignalEntity.class)
				.eq(RuleSignalEntity::getId, job.getTargetId()).last("FOR UPDATE"));
		if (signal == null || !"RULE_TRIGGERED".equals(signal.getStatus())) {
			complete(job, EXPIRED, "RULE_INVALIDATED", now);
			return;
		}
		ScenarioCardEntity card = cards.selectOne(lambdaQuery(ScenarioCardEntity.class)
				.eq(ScenarioCardEntity::getId, signal.getCardId()).last("FOR UPDATE"));
		if (card == null || !"TRIGGERED".equals(card.getStatus()) || card.getActiveVersion() != job.getCardVersion() + 1
				|| !Objects.equals(job.getCardVersion(), signal.getCardVersion())) {
			complete(job, EXPIRED, "CARD_VERSION_CHANGED", now);
			return;
		}
		if (!now.isBefore(job.getDeadline())) {
			complete(job, EXPIRED, WAIT_FOR_BAR.equals(job.getErrorCode()) ? "MARKET_DATA_GAP" : "REVIEW_DEADLINE", now);
			return;
		}
		String reason = validator.check(signal, card, now);
		LocalDateTime finished = clock.now();
		if (!finished.isBefore(job.getDeadline())) {
			complete(job, EXPIRED, WAIT_FOR_BAR.equals(reason) ? "MARKET_DATA_GAP" : "REVIEW_DEADLINE", finished);
		}
		else if (WAIT_FOR_BAR.equals(reason)) {
			jobs.update(update(job).set(FactorAgentJobEntity::getAvailableAt, finished.plusSeconds(1))
					.set(FactorAgentJobEntity::getErrorCode, WAIT_FOR_BAR));
		}
		else {
			complete(job, reason == null ? CONFIRMED : EXPIRED, reason, finished);
		}
	}

	private void complete(FactorAgentJobEntity job, String status, String error, LocalDateTime now) {
		jobs.update(clearLease(update(job)).set(FactorAgentJobEntity::getStatus, status)
				.set(FactorAgentJobEntity::getErrorCode, error).set(FactorAgentJobEntity::getFinishedAt, now));
		if (REVIEW.equals(job.getTask())) {
			RuleSignalEntity signal = signals.selectById(job.getTargetId());
			if (signal != null) {
				feed.append(signal.getId(), signal.getStatus(), "AGENT_" + status, now);
			}
		}
	}

	private FactorAgentJobEntity lockJob(Long id) {
		return jobs.selectOne(lambdaQuery(FactorAgentJobEntity.class).eq(FactorAgentJobEntity::getId, id).last("FOR UPDATE"));
	}

	private void closeAttempt(FactorAgentJobEntity job, LocalDateTime completed, String status, String error,
			String runId, String response) {
		FactorAgentAttemptEntity attempt = attempts.selectOne(lambdaQuery(FactorAgentAttemptEntity.class)
				.eq(FactorAgentAttemptEntity::getJobId, job.getId()).eq(FactorAgentAttemptEntity::getAttemptNo, job.getAttemptCount()));
		attempts.update(lambdaUpdate(FactorAgentAttemptEntity.class).eq(FactorAgentAttemptEntity::getId, attempt.getId())
				.eq(FactorAgentAttemptEntity::getStatus, RUNNING).set(FactorAgentAttemptEntity::getStatus, status)
				.set(FactorAgentAttemptEntity::getErrorCode, error).set(FactorAgentAttemptEntity::getWorkflowRunId, runId)
				.set(FactorAgentAttemptEntity::getResponse, response).set(FactorAgentAttemptEntity::getFinishedAt, completed)
				.set(FactorAgentAttemptEntity::getDurationMillis, Duration.between(attempt.getStartedAt(), completed).toMillis()));
	}

	private static LambdaUpdateWrapper<FactorAgentJobEntity> update(FactorAgentJobEntity job) {
		return lambdaUpdate(FactorAgentJobEntity.class).eq(FactorAgentJobEntity::getId, job.getId());
	}

	private static LambdaUpdateWrapper<FactorAgentJobEntity> clearLease(LambdaUpdateWrapper<FactorAgentJobEntity> update) {
		return update.set(FactorAgentJobEntity::getLeaseToken, null).set(FactorAgentJobEntity::getLeaseUntil, null);
	}

	@FunctionalInterface
	interface ReviewValidator {

		String check(RuleSignalEntity signal, ScenarioCardEntity card, LocalDateTime now);

	}

}
