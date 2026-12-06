package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.entity.IntradayDayEntity;
import com.mx.nqboard.factor.api.entity.IntradayMinuteEntity;
import com.mx.nqboard.factor.api.entity.IntradayNoticeEntity;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.api.entity.ScenarioVersionEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.mx.nqboard.factor.api.enums.IngestDataset.DAILY;
import static com.mx.nqboard.factor.api.enums.IngestDataset.INDEX_DAILY;
import static com.mx.nqboard.factor.service.impl.TushareIntradaySource.BENCHMARK;

/**
 * @author SpicyRabbitLeg
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "factor.intraday", name = "enabled", havingValue = "true")
class FactorIntradayWorker {

	private static final LocalTime PREOPEN = LocalTime.of(8, 30);
	private static final LocalTime AUCTION_START = LocalTime.of(9, 26);
	private static final LocalTime OPEN = LocalTime.of(9, 30);
	private static final Set<String> TERMINAL = Set.of("CANCELLED", "INVALIDATED", "INDETERMINATE", "EXPIRED");

	private final FactorIntradayStore store;
	private final FactorDailyDataStore data;
	private final FactorResearchStore clock;
	private final TushareIntradaySource source;
	private final ObjectMapper mapper;
	private int repairRotation;
	private volatile String announcementStatus = "PENDING";

	// Announcements publish on non-trading days as well. Keep this poll independent of minute collection.
	@Scheduled(fixedDelayString = "${factor.intraday.notice-poll-millis:300000}", scheduler = "factorIntradayScheduler")
	void pollNews() {
		LocalDate today = clock.now().toLocalDate();
		for (LocalDate date : List.of(today, today.minusDays(1))) {
			TushareIntradaySource.Capture<IntradayNoticeEntity> capture =
					source.notices(date, () -> { });
			store.saveNotices(capture.getRows());
			if (date.equals(today)) {
				announcementStatus = capture.getStatus();
			}
			if (Set.of("PERMISSION_DENIED", "TOKEN_UNCONFIGURED").contains(capture.getStatus())) {
				break;
			}
		}
	}

	@Scheduled(fixedDelayString = "${factor.intraday.repair-poll-millis:120000}", scheduler = "factorIntradayScheduler")
	void repairMinutes() {
		LocalDateTime now = clock.now();
		LocalDate date = now.toLocalDate();
		if (!insideCollectionWindow(now) || now.toLocalTime().isBefore(IntradayVwapRule.FIRST_SETUP)) {
			return;
		}
		IntradayDayEntity day = store.day(date);
		if (day == null || !"MONITORING".equals(day.getStatus())) {
			return;
		}
		List<ScenarioCardEntity> cards = store.cards(date);
		if (cards.isEmpty()) {
			return;
		}
		JsonNode feeds = store.json(day.getDetail());
		boolean needsIndex = !"PERMISSION_DENIED".equals(feeds.path("benchmarkMinutes").asText());
		Set<String> codes = observationCodes(cards);
		store.ranking(cards.get(0).getSelectionRunId()).stream().filter(rank -> "NEAR_MISS".equals(rank.getSelectionStatus()))
				.map(RankItemEntity::getObjectCode).forEach(codes::add);
		if (!needsIndex) {
			codes.remove(BENCHMARK);
		}
		LocalDateTime end = now.minusSeconds(IntradayVwapRule.GRACE_SECONDS);
		List<LocalDateTime> expected = IntradayVwapRule.minutes(date, end);
		Set<String> missing = store.missingMinutes(date, end, expected.size(), codes);
		List<String> sorted = missing.stream().sorted().toList();
		List<IntradayMinuteEntity> repair = new ArrayList<>();
		for (int i = 0; i < Math.min(4, sorted.size()); i++) {
			String code = sorted.get(Math.floorMod(repairRotation++, sorted.size()));
			String api = BENCHMARK.equals(code) ? "rt_idx_min_daily" : "rt_min_daily";
			repair.addAll(source.minutes(date, List.of(code), api, () -> { }).getRows());
		}
		if (!repair.isEmpty()) {
			String lease = store.claim(date);
			if (lease != null) {
				try {
					store.saveMinutes(date, lease, repair);
				}
				finally {
					store.release(date, lease);
				}
			}
		}
	}

	@Scheduled(fixedDelayString = "${factor.intraday.poll-millis:8000}", scheduler = "factorIntradayScheduler")
	void poll() {
		LocalDateTime now = clock.now();
		LocalTime time = now.toLocalTime();
		if (time.isBefore(PREOPEN) || time.isAfter(LocalTime.of(15, 5))
				|| time.isAfter(LocalTime.of(11, 30, 45)) && time.isBefore(IntradayVwapRule.AFTERNOON)) {
			return;
		}
		LocalDate target = now.toLocalDate();
		String lease = store.claim(target);
		if (lease == null) {
			return;
		}
		try {
			run(target, lease, now);
		}
		catch (RuntimeException ex) {
			log.error("Intraday work failed for target {}", target, ex);
		}
		finally {
			store.release(target, lease);
		}
	}

	private void run(LocalDate date, String lease, LocalDateTime started) {
		IntradayDayEntity state = store.day(date);
		if (Set.of("SESSION_ENDED", "MARKET_CLOSED").contains(state.getStatus())) {
			return;
		}
		ObjectNode health = (ObjectNode) store.json(state.getDetail());
		health.put("announcementSource", announcementStatus);
		SelectionRunEntity run = store.readyRun(date);
		if (run == null) {
			Boolean open = data.calendar(date, date, started).getDays().get(date);
			String status = Boolean.FALSE.equals(open) ? "MARKET_CLOSED" : "WAITING_SELECTION";
			health.put("calendarStatus", open == null ? "UNKNOWN" : open ? "OPEN" : "CLOSED");
			if ("WAITING_SELECTION".equals(status) && !status.equals(state.getStatus())) {
				log.warn("No published selection for intraday target {}", date);
			}
			store.status(date, lease, status, health);
			return;
		}

		List<ScenarioCardEntity> cards = store.cards(date);
		long pinnedRun = cards.isEmpty() ? health.path("selectionRunId").asLong(run.getId()) : cards.get(0).getSelectionRunId();
		if (pinnedRun != run.getId()) {
			run = store.run(pinnedRun);
		}
		List<RankItemEntity> ranks = store.ranking(pinnedRun);
		if (run.getSelectedCount() > cards.size()) {
			createCards(run, ranks, cards, lease);
			cards = store.cards(date);
		}
		health.put("selectionDate", run.getTradeDate().toString());
		health.put("selectionRunId", Long.toString(pinnedRun));
		health.put("cardCount", cards.size());

		Runnable renew = () -> store.renew(date, lease);
		if (!started.toLocalTime().isBefore(AUCTION_START)) {
			calibrate(date, lease, cards, health, renew);
		}
		LocalDateTime end = date.atTime(IntradayVwapRule.LAST).plusSeconds(IntradayVwapRule.GRACE_SECONDS);
		boolean inSession = insideCollectionWindow(started);
		if (inSession) {
			collect(date, lease, cards, ranks, health, renew);
		}
		LocalDateTime cutoff = clock.now();
		if (inSession || !cutoff.isBefore(end)) {
			evaluate(date, lease, cards, cutoff, health);
		}
		String status = !cutoff.isBefore(end) ? "SESSION_ENDED" : cards.isEmpty() ? "EMPTY_POOL"
				: inSession ? "MONITORING" : "CARDS_READY";
		store.status(date, lease, status, health);
	}

	private static boolean insideCollectionWindow(LocalDateTime now) {
		LocalTime time = now.toLocalTime();
		return !time.isBefore(IntradayVwapRule.FIRST)
				&& time.isBefore(IntradayVwapRule.MORNING_END.plusSeconds(IntradayVwapRule.GRACE_SECONDS))
				|| !time.isBefore(IntradayVwapRule.AFTERNOON)
				&& time.isBefore(IntradayVwapRule.LAST.plusSeconds(IntradayVwapRule.GRACE_SECONDS));
	}

	private void createCards(SelectionRunEntity run, List<RankItemEntity> ranks, List<ScenarioCardEntity> existing,
			String lease) {
		Map<com.mx.nqboard.factor.api.enums.IngestDataset, IngestSliceEntity> inputs = data.snapshotInputs(run.getSnapshotId());
		Map<String, FactorDailyDataStore.Bar> bars = data.bars(inputs.get(DAILY));
		FactorDailyDataStore.Bar benchmark = data.bars(inputs.get(INDEX_DAILY)).get(BENCHMARK);
		Set<String> existingCodes = existing.stream().map(ScenarioCardEntity::getStockCode).collect(Collectors.toSet());
		for (RankItemEntity rank : ranks) {
			if (!"SELECTED".equals(rank.getSelectionStatus()) || existingCodes.contains(rank.getObjectCode())) {
				continue;
			}
			LocalDateTime seen = clock.now();
			LocalDateTime planned = run.getTargetDate().atTime(PREOPEN);
			boolean late = seen.isAfter(planned.plusMinutes(1))
					|| run.getCreateTime() != null && run.getCreateTime().isAfter(planned);
			LocalDateTime cutoff = late ? seen : planned;
			JsonNode factors = store.json(rank.getDetail());
			ScenarioCardEntity card = new ScenarioCardEntity();
			card.setSelectionRunId(run.getId());
			card.setSnapshotId(run.getSnapshotId());
			card.setSelectionDate(run.getTradeDate());
			card.setTargetDate(run.getTargetDate());
			card.setStockCode(rank.getObjectCode());
			card.setStockName(factors.path("name").asText(rank.getObjectCode()));
			card.setSectorCode(rank.getSectorCode());
			ObjectNode plan = mapper.createObjectNode().put("strategyVersion", run.getStrategyVersion())
					.put("pattern", IntradayVwapRule.PATTERN).put("benchmarkCode", BENCHMARK)
					.put("rankItemId", rank.getId().toString()).put("rank", rank.getRankNo())
					.put("band", IntradayVwapRule.BAND).put("maxMinutes", IntradayVwapRule.WINDOW)
					.put("minPeers", 3).put("minCoverage", new BigDecimal("0.8"))
					.put("graceSeconds", IntradayVwapRule.GRACE_SECONDS)
					.put("validUntil", run.getTargetDate().atTime(IntradayVwapRule.LAST).toString());
			plan.set("selectionFactors", factors);
			plan.set("peers", mapper.valueToTree(peers(rank, ranks, bars)));
			if (benchmark != null && benchmark.getClose() != null && benchmark.getClose().signum() > 0) {
				plan.put("benchmarkClose", benchmark.getClose());
				plan.put("benchmarkRecordId", Long.toString(benchmark.getId()));
			}
			card.setPlan(plan.toString());
			ObjectNode detail = mapper.createObjectNode().put("late", late).put("generatedAt", seen.toString())
					.put("scheduledAt", planned.toString()).put("auctionStatus", "PENDING")
					.put("announcementSource", announcementStatus);
			detail.set("announcements", announcements(card, cutoff));
			store.create(lease, card, cutoff, detail);
		}
	}

	private List<Peer> peers(RankItemEntity candidate, List<RankItemEntity> ranks, Map<String, FactorDailyDataStore.Bar> bars) {
		if (candidate.getSectorCode() == null) {
			return List.of();
		}
		return ranks.stream().filter(rank -> candidate.getSectorCode().equals(rank.getSectorCode()))
				.map(RankItemEntity::getObjectCode).filter(code -> !candidate.getObjectCode().equals(code))
				.filter(code -> {
					FactorDailyDataStore.Bar bar = bars.get(code);
					return bar != null && bar.getClose() != null && bar.getClose().signum() > 0
							&& bar.getAmount() != null && bar.getAmount().signum() > 0;
				}).sorted(Comparator.<String, BigDecimal>comparing(code -> bars.get(code).getAmount()).reversed()
						.thenComparing(Comparator.naturalOrder()))
				.limit(5).map(code -> {
					FactorDailyDataStore.Bar bar = bars.get(code);
					return new Peer(code, bar.getClose(), bar.getAmount(), Long.toString(bar.getId()));
				}).toList();
	}

	private void calibrate(LocalDate date, String lease, List<ScenarioCardEntity> cards, ObjectNode health, Runnable renew) {
		boolean preopen = clock.now().toLocalTime().isBefore(OPEN);
		boolean finalize = !preopen && !health.path("auctionFinalized").asBoolean();
		List<ScenarioCardEntity> pending = cards.stream().filter(card -> "AWAITING_AUCTION".equals(card.getStatus())
				|| (preopen || finalize) && Set.of("OBSERVING", "ACTIVE").contains(card.getStatus())).toList();
		if (pending.isEmpty()) {
			return;
		}
		LocalDateTime started = clock.now();
		if (preopen && health.hasNonNull("auctionCheckedAt")
				&& started.isBefore(LocalDateTime.parse(health.path("auctionCheckedAt").asText()).plusSeconds(20))) {
			return;
		}
		health.put("auctionCheckedAt", started.toString());
		String lastAuctionSource = health.path("auctionSource").asText();
		boolean requestAuction = preopen && pending.stream().anyMatch(card -> !"ACTIVE".equals(card.getStatus()))
				&& !"PERMISSION_DENIED".equals(lastAuctionSource)
				&& !"TOKEN_UNCONFIGURED".equals(lastAuctionSource);
		TushareIntradaySource.Capture<ObjectNode> auction = requestAuction ? source.auction(date, renew)
				: new TushareIntradaySource.Capture<>(lastAuctionSource.isBlank() ? "WINDOW_MISSED" : lastAuctionSource, List.of());
		LocalDateTime observed = clock.now();
		Map<String, ObjectNode> auctionRows = observed.toLocalTime().isBefore(OPEN)
				? source.validAuctionRows(date, auction) : Map.of();
		health.put("auctionSource", auction.getStatus());
		TushareIntradaySource.Capture<ObjectNode> suspension = source.suspensions(date, renew);
		Set<String> suspended = source.suspended(date, suspension);
		LocalDateTime cutoff = clock.now();
		health.put("suspensionSource", suspension.getStatus());
		for (ScenarioCardEntity card : pending) {
			ObjectNode auctionRow = auctionRows.get(card.getStockCode());
			ScenarioVersionEntity prior = store.active(card);
			ObjectNode detail = (ObjectNode) store.json(prior.getDetail());
			boolean isSuspended = suspended.contains(card.getStockCode());
			boolean confirmed = auctionRow != null || "CONFIRMED".equals(detail.path("auctionStatus").asText());
			boolean auctionChanged = auctionRow != null && !auctionRow.equals(detail.path("auction"));
			String status = isSuspended ? "CANCELLED" : confirmed ? "ACTIVE" : "OBSERVING";
			ArrayNode newEvidence = announcements(card, cutoff);
			if (status.equals(card.getStatus()) && !auctionChanged
					&& newEvidence.equals(detail.path("announcements"))
					&& auction.getStatus().equals(detail.path("auctionSource").asText())
					&& announcementStatus.equals(detail.path("announcementSource").asText())
					&& suspension.getStatus().equals(detail.path("suspensionSource").asText())) {
				continue;
			}
			detail.put("auctionStatus", confirmed ? "CONFIRMED" : "UNCONFIRMED");
			if (!confirmed || auctionChanged) {
				detail.put("auctionSource", auction.getStatus());
				detail.put("auctionObservedAt", observed.toString());
			}
			detail.put("suspensionSource", suspension.getStatus());
			detail.put("announcementSource", announcementStatus);
			detail.set("announcements", newEvidence);
			if (isSuspended) {
				detail.put("reason", "FULL_DAY_SUSPENSION");
				detail.set("suspensionEvidence", mapper.valueToTree(suspension.getRows().stream()
						.filter(row -> card.getStockCode().equals(row.path("ts_code").asText())).toList()));
			}
			if (auctionChanged) {
				detail.set("auction", auctionRow);
				detail.put("confirmedBy", "OPEN_AUCTION");
			}
			store.transition(lease, card, "AUCTION_CALIBRATION", status, cutoff, detail);
		}
		if (finalize) {
			health.put("auctionFinalized", true);
		}
	}

	private ArrayNode announcements(ScenarioCardEntity card, LocalDateTime cutoff) {
		ArrayNode evidence = mapper.createArrayNode();
		store.evidence(card, cutoff).forEach(row -> {
			ObjectNode item = evidence.addObject().put("id", row.getId().toString()).put("source", "anns_d")
					.put("title", row.getTitle()).put("url", row.getUrl()).put("availableAt", row.getAvailableAt().toString());
			if (row.getEventAt() != null) {
				item.put("eventAt", row.getEventAt().toString());
			}
		});
		return evidence;
	}

	private void collect(LocalDate date, String lease, List<ScenarioCardEntity> cards, List<RankItemEntity> ranks,
			ObjectNode health, Runnable renew) {
		Set<String> codes = new LinkedHashSet<>();
		cards.stream().filter(card -> !"CANCELLED".equals(card.getStatus())).forEach(card -> {
			codes.add(card.getStockCode());
			store.json(card.getPlan()).path("peers").forEach(peer -> codes.add(peer.path("code").asText()));
		});
		ranks.stream().filter(rank -> "NEAR_MISS".equals(rank.getSelectionStatus()))
				.map(RankItemEntity::getObjectCode).forEach(codes::add);
		var stocks = source.minutes(date, new ArrayList<>(codes), "rt_min", renew);
		store.saveMinutes(date, lease, stocks.getRows());
		health.put("stockMinutes", stocks.getStatus());
		if (!cards.isEmpty() && !"PERMISSION_DENIED".equals(health.path("benchmarkMinutes").asText())) {
			var benchmark = source.minutes(date, List.of(BENCHMARK), "rt_idx_min", renew);
			store.saveMinutes(date, lease, benchmark.getRows());
			health.put("benchmarkMinutes", benchmark.getStatus());
		}
	}

	private void evaluate(LocalDate date, String lease, List<ScenarioCardEntity> cards, LocalDateTime cutoff,
			ObjectNode health) {
		Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> bars = store.observations(date, observationCodes(cards), cutoff);
		for (ScenarioCardEntity card : cards) {
			if (TERMINAL.contains(card.getStatus())) {
				continue;
			}
			ScenarioVersionEntity version = store.active(card);
			ObjectNode detail = (ObjectNode) store.json(version.getDetail());
			JsonNode plan = store.json(card.getPlan());
			// Late cards may use earlier visible bars for VWAP, but cannot enter a setup before the card exists.
			LocalDateTime eligibleFrom = LocalDateTime.parse(detail.path("generatedAt").asText());
			Map<String, BigDecimal> peers = peerBaselines(plan);
			IntradayVwapRule.Plan rule = new IntradayVwapRule.Plan(date, eligibleFrom,
					card.getStockCode(), peers, BENCHMARK, plan.path("benchmarkClose").isNumber()
					? plan.path("benchmarkClose").decimalValue() : null);
			if ("TRIGGERED".equals(card.getStatus())) {
				checkInvalidation(lease, card, detail, rule, bars, cutoff);
				continue;
			}
			IntradayVwapRule.Result result = IntradayVwapRule.evaluate(rule, bars, cutoff);
			switch (result.getReason()) {
				case "TRIGGERED" -> {
					if (!IntradayVwapRule.publishable(result.getMinute(), cutoff)) {
						detail.put("reason", "TRIGGER_ARRIVED_TOO_LATE");
						store.transition(lease, card, "INTRADAY", "INDETERMINATE", cutoff, detail);
						continue;
					}
					if (!"ACTIVE".equals(card.getStatus())) {
						detail.put("confirmedBy", "CLOSED_MINUTES_AND_PEERS");
						store.transition(lease, card, "INTRADAY", "ACTIVE", cutoff, detail);
					}
					detail.put("reason", result.getReason());
					detail.put("triggerMinute", result.getMinute().toString());
					detail.put("referencePrice", result.getPrice());
					detail.put("pullbackMinute", result.getPullbackMinute().toString());
					detail.put("pullbackLow", result.getPullbackLow());
					detail.set("strength", mapper.valueToTree(result.getStrength()));
					detail.set("minutes", minuteEvidence(result.getPoints()));
					detail.set("plan", plan);
					store.trigger(lease, card, result, detail);
				}
				case "STOCK_MINUTE_GAP", "WINDOW_DATA_GAP", "PEER_OR_BENCHMARK_GAP", "WINDOW_EXPIRED",
						"PULLBACK_INVALIDATED", "SESSION_ENDED" -> {
					String status = switch (result.getReason()) {
						case "STOCK_MINUTE_GAP", "WINDOW_DATA_GAP", "PEER_OR_BENCHMARK_GAP" -> "INDETERMINATE";
						case "SESSION_ENDED" -> "EXPIRED";
						default -> "INVALIDATED";
					};
					detail.put("reason", result.getReason());
					detail.set("minutes", minuteEvidence(result.getPoints()));
					detail.set("feeds", health.deepCopy());
					store.transition(lease, card, "INTRADAY", status, cutoff, detail);
				}
				default -> { }
			}
		}
	}

	private ArrayNode minuteEvidence(List<IntradayVwapRule.Point> points) {
		ArrayNode timeline = mapper.createArrayNode();
		for (IntradayVwapRule.Point point : points) {
			timeline.addObject().put("minute", point.getMinute().toString()).put("close", point.getClose())
					.put("vwap", point.getVwap()).put("barId", point.getBarId()).put("gap", point.isGap());
		}
		return timeline;
	}

	private void checkInvalidation(String lease, ScenarioCardEntity card, ObjectNode detail, IntradayVwapRule.Plan plan,
			Map<LocalDateTime, Map<String, IntradayVwapRule.Quote>> bars, LocalDateTime cutoff) {
		LocalDateTime trigger = LocalDateTime.parse(detail.path("triggerMinute").asText());
		BigDecimal low = detail.path("pullbackLow").decimalValue();
		for (LocalDateTime minute : IntradayVwapRule.minutes(card.getTargetDate(), cutoff)) {
			if (!minute.isAfter(trigger)) {
				continue;
			}
			Map<String, IntradayVwapRule.Quote> values = bars.getOrDefault(minute, Map.of());
			IntradayVwapRule.Quote bar = values.get(card.getStockCode());
			IntradayVwapRule.Strength strength = IntradayVwapRule.strength(plan, values);
			if ((bar == null || !strength.isUsable()) && cutoff.isBefore(minute.plusSeconds(IntradayVwapRule.GRACE_SECONDS))) {
				return;
			}
			String reason = bar != null && bar.getVolume().signum() > 0 && bar.getLow().compareTo(low) < 0 ? "POST_TRIGGER_LOWER_LOW"
					: strength.isUsable() && !strength.isStrong() ? "POST_TRIGGER_PEERS_WEAKENED" : null;
			if (reason != null) {
				ObjectNode invalidation = mapper.createObjectNode().put("reason", reason).put("minute", minute.toString())
						.put("visibleAt", cutoff.toString());
				invalidation.set("strength", mapper.valueToTree(strength));
				if (bar != null) {
					invalidation.put("barId", bar.getId());
				}
				detail.set("invalidation", invalidation);
				store.invalidate(lease, card, cutoff, invalidation, detail);
				return;
			}
		}
	}

	private Set<String> observationCodes(List<ScenarioCardEntity> cards) {
		Set<String> codes = new LinkedHashSet<>();
		codes.add(BENCHMARK);
		for (ScenarioCardEntity card : cards) {
			codes.add(card.getStockCode());
			codes.addAll(peerBaselines(store.json(card.getPlan())).keySet());
		}
		return codes;
	}

	private Map<String, BigDecimal> peerBaselines(JsonNode plan) {
		Map<String, BigDecimal> peers = new LinkedHashMap<>();
		plan.path("peers").forEach(peer -> peers.put(peer.path("code").asText(), peer.path("lastClose").decimalValue()));
		return peers;
	}

	@lombok.Value
	static class Peer {
		String code;
		BigDecimal lastClose;
		BigDecimal turnoverYuan;
		String sourceRecordId;
	}

}
