package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import lombok.Value;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.mx.nqboard.factor.service.impl.DailyResearchInputs.positive;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;

class ReplayBook {

	private static final MathContext PRECISION = MathContext.DECIMAL128;
	private static final BigDecimal LOT = BigDecimal.valueOf(100);
	private static final LocalDate TRANSFER_CHANGE = LocalDate.of(2022, 4, 29);
	private static final LocalDate STAMP_CHANGE = LocalDate.of(2023, 8, 28);
	private static final LocalTime OPEN = LocalTime.of(9, 30);

	private final BacktestRunEntity run;
	private final BacktestGroupEnum group;
	private final ReplayPolicy policy;
	private final ObjectMapper mapper;
	private final boolean costs;
	private final boolean write;
	private final Map<String, Position> positions = new LinkedHashMap<>();
	private final Map<LocalDate, BigDecimal> receivable = new TreeMap<>();
	private final List<Map<String, Object>> curve = new ArrayList<>();
	private final List<RoundTrip> trips = new ArrayList<>();
	private final Map<String, Integer> outcomes = new LinkedHashMap<>();
	private BigDecimal cash;
	private BigDecimal peak;
	private BigDecimal drawdown = ZERO;
	private BigDecimal turnover = ZERO;
	private int attempts;
	private int fills;
	private int cashDays;

	ReplayBook(BacktestRunEntity run, BacktestGroupEnum group, ReplayPolicy policy, ObjectMapper mapper, boolean costs, boolean write) {
		this.run = run;
		this.group = group;
		this.policy = policy;
		this.mapper = mapper;
		this.costs = costs;
		this.write = write;
		this.cash = run.getInitialCash();
		this.peak = cash;
	}

	Set<String> symbols() {
		return Set.copyOf(positions.keySet());
	}

	boolean pending() {
		return !positions.isEmpty() || !receivable.isEmpty();
	}

	void tick(LocalDate day, DailyResearchInputs.TradeDay market, Selection selection, ReplayMarketTape.Frame tape,
			Map<String, FactorDailyDataStore.Row> actionRows, List<BacktestFillEntity> events) {
		settle(day, market, actionRows, events);
		List<Order> orders = orders(selection, tape, day, events);
		Map<String, NavigableMap<LocalDateTime, ReplayMarketTape.Bar>> bars = tape.getBars();
		Set<String> minuteExit = new LinkedHashSet<>();
		for (Position position : List.copyOf(positions.values())) {
			if (position.available == 0 || !day.isAfter(position.acquired) || day.isBefore(position.order.selection.getExit())) continue;
			var data = bars.get(position.order.code);
			if (group.usesMinutes() && data != null && data.containsKey(day.atTime(IntradayVwapRule.FIRST))) {
				minuteExit.add(position.order.code);
			}
			else {
				sell(position, day, market, null, events);
			}
		}
		if (!group.usesMinutes()) {
			for (Order order : orders) buy(order, day, market, null, events);
		}
		else if (!orders.isEmpty() || !minuteExit.isEmpty()) {
			for (LocalDateTime time : IntradayVwapRule.minutes(day, day.atTime(IntradayVwapRule.LAST))) {
				for (String code : minuteExit) {
					Position holding = positions.get(code);
					var quote = bar(bars, code, time);
					if (holding != null && holding.available > 0 && quote != null) sell(holding, day, market, quote, events);
				}
				for (Order order : orders) {
					if (order.remaining == 0 || !order.window.contains(time)) continue;
					if (order.decision.getInvalidAt() != null
							&& !time.minusMinutes(1).isBefore(order.decision.getInvalidAt())) {
						cancel(order, day, time.minusMinutes(1), "SIGNAL_INVALIDATED_BEFORE_FILL", events);
					}
					else {
						var quote = bar(bars, order.code, time);
						if (quote != null) {
							order.sawExecutionBar = true;
							buy(order, day, market, quote, events);
						}
						if (order.remaining != 0 && time.equals(order.window.get(order.window.size() - 1))) {
							cancel(order, day, time, order.sawExecutionBar ? "ENTRY_WINDOW_EXPIRED" : "EXECUTION_MINUTE_GAP", events);
						}
					}
				}
			}
		}

		int unpriced = 0;
		for (Position position : positions.values()) {
			var bar = market.getBars().get(position.order.code);
			if (bar != null && positive(bar.getClose())) position.mark = bar.getClose();
			else unpriced++;
		}
		BigDecimal equity = equity();
		peak = peak.max(equity);
		drawdown = drawdown.max(ONE.subtract(equity.divide(peak, PRECISION)));
		if (positions.isEmpty() && market.isComplete()) cashDays++;
		curve.add(Map.of("date", day.toString(), "equity", money(equity), "cash", money(cash), "netValue",
				equity.divide(run.getInitialCash(), 8, RoundingMode.HALF_UP), "dataComplete", market.isComplete(),
				"unpricedHoldings", unpriced, "receivable", money(receivable.values().stream().reduce(ZERO, BigDecimal::add))));
	}

	private List<Order> orders(Selection selection, ReplayMarketTape.Frame tape, LocalDate day, List<BacktestFillEntity> events) {
		if (selection == null || selection.ranks.getSelected().isEmpty()) return List.of();
		var rank = selection.ranks;
		List<String> symbols = switch (group) {
			case CANDIDATE, MINUTE_RULE, AGENT_REVIEW -> rank.getSelected();
			case NEAR_MISS -> rank.getNearMiss();
			case UNIVERSE_EQUAL -> rank.getUniverse();
		};
		if (symbols.isEmpty()) return List.of();
		BigDecimal slot = equity().divide(BigDecimal.valueOf(rank.getCapacity()), PRECISION);
		if (group == BacktestGroupEnum.UNIVERSE_EQUAL) {
			slot = slot.multiply(BigDecimal.valueOf(rank.getSelected().size())).divide(BigDecimal.valueOf(symbols.size()), PRECISION);
		}
		List<Order> orders = new ArrayList<>();
		for (String code : symbols) {
			var stat = selection.byCode.get(code);
			Object averageAmount = stat != null ? stat.getDetail().get("averageAmount") : null;
			BigDecimal cap = averageAmount instanceof BigDecimal
					? ((BigDecimal) averageAmount).multiply(ReplayPolicy.PRIOR_LIQUIDITY) : ZERO;
			Order order = new Order(selection, code, slot, cap, tape.getDecisions().get(code));
			if (group.usesMinutes()) {
				var decision = order.decision;
				if (decision == null) continue;
				LocalDateTime at = group == BacktestGroupEnum.MINUTE_RULE ? decision.getRuleAt() : decision.getAgentAt();
				String status = group == BacktestGroupEnum.MINUTE_RULE ? decision.getRuleStatus() : decision.getAgentStatus();
				if (at == null) {
					if (!"NOT_REQUIRED".equals(status)) event(order, day.atTime(OPEN), "BUY", status, 0, null, null,
							null, null, 0, "NO_ORDER", events);
					continue;
				}
				order.window = ReplayMarketTape.entryWindow(day, at);
				if (order.window.isEmpty()) {
					event(order, at, "BUY", "NO_TRADABLE_MINUTE_AFTER_DECISION", 0, null, null, null, null, 0, "NO_ORDER", events);
					continue;
				}
			}
			orders.add(order);
		}
		return orders;
	}

	private void buy(Order order, LocalDate day, DailyResearchInputs.TradeDay market, ReplayMarketTape.Bar quote,
			List<BacktestFillEntity> events) {
		Offer offer = offer(day, market, order.code, quote, true);
		Position holding = positions.get(order.code);
		String reject = holding != null && holding.order != order ? "POSITION_ALREADY_OPEN" : offer.reason;
		if (reject != null) {
			execution(order, offer, "BUY", reject, 0, null, null, null, Math.max(0, order.remaining), events);
			if (quote == null || "POSITION_ALREADY_OPEN".equals(reject)) order.remaining = 0;
			return;
		}
		BigDecimal budget = (quote == null ? order.budget.min(order.dailyLiquidity) : order.budget).min(cash).max(ZERO);
		if (order.remaining < 0) order.remaining = affordable(order.budget, offer.price, day, Long.MAX_VALUE);
		if (order.remaining == 0) {
			execution(order, offer, "BUY", "INSUFFICIENT_CASH_OR_LOT", 0, null, null, null, 0, events);
			return;
		}
		long target = order.remaining;
		long cap = quote == null ? target : lot(quote.getVolume().multiply(policy.getParticipationRate()));
		long quantity = affordable(budget, offer.price, day, Math.min(target, cap));
		if (quantity == 0) {
			execution(order, offer, "BUY", cap == 0 ? "VOLUME_PARTICIPATION_LIMIT" : "INSUFFICIENT_CASH_OR_LOT",
					0, null, null, null, target, events);
			if (cap != 0 || quote == null) order.remaining = 0;
			return;
		}
		BigDecimal amount = offer.price.multiply(BigDecimal.valueOf(quantity));
		BigDecimal fee = fee(day, amount, false);
		BigDecimal spend = amount.add(fee);
		cash = cash.subtract(spend);
		turnover = turnover.add(amount);
		order.remaining -= quantity;
		order.budget = order.budget.subtract(spend);
		if (holding == null) {
			holding = new Position(order, day, market.factor(order.code), offer.price);
			positions.put(order.code, holding);
		}
		holding.available += quantity;
		holding.cost = holding.cost.add(spend);
		execution(order, offer, "BUY", quantity < target ? "PARTIAL_FILL" : null, quantity, offer.price, fee, ZERO, target, events);
		if (quote == null) order.remaining = 0;
	}

	private void sell(Position holding, LocalDate day, DailyResearchInputs.TradeDay market, ReplayMarketTape.Bar quote,
			List<BacktestFillEntity> events) {
		Order order = holding.order;
		Offer offer = offer(day, market, order.code, quote, false);
		long target = holding.available;
		if (offer.reason != null) {
			execution(order, offer, "SELL", offer.reason, 0, null, null, null, target, events);
			return;
		}
		long cap = quote == null ? order.dailyLiquidity.divide(offer.price, PRECISION).longValue()
				: quote.getVolume().multiply(policy.getParticipationRate()).longValue();
		long quantity = cap >= target ? target : lot(BigDecimal.valueOf(cap));
		if (quantity == 0) {
			execution(order, offer, "SELL", quote == null ? "DAILY_LIQUIDITY_LIMIT" : "VOLUME_PARTICIPATION_LIMIT",
					0, null, null, null, target, events);
			return;
		}
		BigDecimal amount = offer.price.multiply(BigDecimal.valueOf(quantity));
		BigDecimal fee = fee(day, amount, true);
		BigDecimal adjustment = money(amount.multiply(holding.factorMultiplier.subtract(ONE)));
		BigDecimal proceeds = amount.add(adjustment).subtract(fee);
		if (cash.add(proceeds).signum() < 0) {
			execution(order, offer, "SELL", "INSUFFICIENT_CASH_FOR_FEE", 0, null, null, null, target, events);
			return;
		}
		holding.available -= quantity;
		holding.proceeds = holding.proceeds.add(proceeds);
		cash = cash.add(proceeds);
		turnover = turnover.add(amount);
		execution(order, offer, "SELL", quantity < target ? "PARTIAL_FILL" : null, quantity, offer.price, fee, adjustment, target, events);
		if (holding.available == 0 && holding.bonus.isEmpty()) {
			var rank = order.selection.byCode.get(order.code);
			trips.add(new RoundTrip(order.selection.date, day, order.selection.ranks.getGate(),
					rank == null ? null : rank.getSector(), rank == null ? null : rank.getNumber(),
					holding.proceeds.add(holding.distributions).subtract(holding.cost), holding.cost));
			positions.remove(order.code);
		}
	}

	private void settle(LocalDate day, DailyResearchInputs.TradeDay market, Map<String, FactorDailyDataStore.Row> actions,
			List<BacktestFillEntity> events) {
		pay(day);
		for (Position holding : positions.values()) {
			long ready = holding.bonus.entrySet().stream().filter(item -> !item.getKey().isAfter(day))
					.mapToLong(Map.Entry::getValue).sum();
			holding.available += ready;
			holding.bonus.keySet().removeIf(date -> !date.isAfter(day));
			BigDecimal factor = market.factor(holding.order.code);
			boolean explicit = false;
			for (FactorDailyDataStore.Row row : actions.values()) {
				if (holding.order.code.equals(row.getPayload().path("ts_code").asText())
						&& applyAction(day, holding, row, events)) explicit = true;
			}
			if (positive(factor) && factor.compareTo(holding.factor) != 0) {
				if (!explicit) {
					holding.factorMultiplier = holding.factorMultiplier.multiply(factor.divide(holding.factor, PRECISION));
					event(holding.order, day.atTime(OPEN), "ACTION", "ADJ_FACTOR_FALLBACK", 0, null, null, null,
							Long.toString(market.getAdjusted().get(holding.order.code).getId()), 0, "ADJ_FACTOR", events);
					// Rebase the mark until a post-action close is available.
					holding.mark = holding.mark.multiply(holding.factor.divide(factor, PRECISION));
				}
				holding.factor = factor;
			}
		}
		pay(day);
	}

	private boolean applyAction(LocalDate day, Position holding, FactorDailyDataStore.Row row, List<BacktestFillEntity> events) {
		var payload = row.getPayload();
		var record = LocalDate.parse(payload.path("record_date").asText(), DateTimeFormatter.BASIC_ISO_DATE);
		// A position entered after registration has no entitlement.
		if (holding.acquired.isAfter(record)) return false;
		long shares = holding.totalShares();
		BigDecimal cashPerShare = payload.path("cash_per_share").decimalValue();
		BigDecimal bonus = payload.path("bonus_per_share").decimalValue();
		BigDecimal dividend = money(cashPerShare.multiply(BigDecimal.valueOf(shares)));
		long extra = bonus.multiply(BigDecimal.valueOf(shares)).longValue();
		if (dividend.signum() > 0) {
			LocalDate pay = LocalDate.parse(payload.path("pay_date").asText(), DateTimeFormatter.BASIC_ISO_DATE);
			receivable.merge(pay, dividend, BigDecimal::add);
			holding.distributions = holding.distributions.add(dividend);
		}
		if (extra > 0) {
			LocalDate listing = LocalDate.parse(payload.path("div_listdate").asText(), DateTimeFormatter.BASIC_ISO_DATE);
			if (listing.isAfter(day)) holding.bonus.merge(listing, extra, Long::sum);
			else holding.available += extra;
		}
		holding.mark = holding.mark.subtract(cashPerShare).max(ZERO).divide(ONE.add(bonus), PRECISION);
		event(holding.order, day.atTime(OPEN), "ACTION", "CASH_OR_BONUS", extra, null, null, dividend,
				Long.toString(row.getId()), shares, "CORPORATE_ACTION", events);
		return true;
	}

	private void pay(LocalDate day) {
		for (var receipt : List.copyOf(receivable.entrySet())) {
			if (!receipt.getKey().isAfter(day)) cash = cash.add(receivable.remove(receipt.getKey()));
		}
	}

	private Offer offer(LocalDate day, DailyResearchInputs.TradeDay market, String code, ReplayMarketTape.Bar minute, boolean buy) {
		var dayBar = market.getBars().get(code);
		LocalDateTime time = minute == null ? day.atTime(OPEN) : minute.getEnd().minusMinutes(1);
		Long record = minute == null ? dayBar == null ? null : dayBar.getId() : minute.getId();
		String kind = minute == null ? "DAILY_OPEN_ASSUMPTION" : minute.getSource();
		String error = null;
		BigDecimal limit = buy ? market.upper(code) : market.lower(code);
		BigDecimal open = minute == null ? dayBar == null ? null : dayBar.getOpen() : minute.getOpen();
		if (!market.isComplete()) error = "MARKET_DATA_MISSING";
		else if (dayBar == null || !positive(open)) error = "NO_OPEN_PRICE_OR_SUSPENDED";
		else if (!DailyResearchInputs.validLimits(market.upper(code), market.lower(code))) error = "PRICE_LIMIT_UNAVAILABLE";
		else if (!positive(market.factor(code))) error = "ADJUSTMENT_UNAVAILABLE";
		else if (minute != null && minute.getVolume().signum() <= 0) error = "VOLUME_PARTICIPATION_LIMIT";
		if (error != null) return new Offer(time, null, error, record, kind);
		BigDecimal price = !costs ? open : open.multiply(buy ? ONE.add(policy.getSlippageRate())
				: ONE.subtract(policy.getSlippageRate())).setScale(8, RoundingMode.HALF_UP);
		if (minute != null) price = price.max(minute.getLow()).min(minute.getHigh());
		if (buy && (open.compareTo(limit) >= 0 || price.compareTo(limit) >= 0)) error = "BUY_LIMIT_UP";
		if (!buy && (open.compareTo(limit) <= 0 || price.compareTo(limit) <= 0)) error = "SELL_LIMIT_DOWN";
		return new Offer(time, price, error, record, kind);
	}

	private long affordable(BigDecimal budget, BigDecimal price, LocalDate day, long maximum) {
		if (budget.signum() <= 0 || maximum < 100) return 0;
		long quantity = Math.min(lot(budget.divide(price, PRECISION)), maximum / 100 * 100);
		long low = 0;
		long high = quantity / 100;
		while (low < high) {
			long test = (low + high + 1) / 2;
			BigDecimal amount = price.multiply(BigDecimal.valueOf(test * 100));
			if (amount.add(fee(day, amount, false)).compareTo(budget) <= 0) low = test;
			else high = test - 1;
		}
		return low * 100;
	}

	private BigDecimal fee(LocalDate day, BigDecimal amount, boolean sell) {
		if (!costs || amount.signum() == 0) return ZERO;
		BigDecimal transfer = new BigDecimal(day.isBefore(TRANSFER_CHANGE) ? "0.00002" : "0.00001");
		BigDecimal tax = sell ? new BigDecimal(day.isBefore(STAMP_CHANGE) ? "0.001" : "0.0005") : ZERO;
		return money(amount.multiply(policy.getCommissionRate()).max(policy.getMinimumCommission())
				.add(amount.multiply(transfer.add(tax))));
	}

	private BigDecimal equity() {
		BigDecimal total = cash.add(receivable.values().stream().reduce(ZERO, BigDecimal::add));
		for (Position holding : positions.values()) {
			total = total.add(holding.mark.multiply(BigDecimal.valueOf(holding.totalShares())).multiply(holding.factorMultiplier));
		}
		return total;
	}

	Map<String, Object> report() {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("returnRate", equity().divide(run.getInitialCash(), 8, RoundingMode.HALF_UP).subtract(ONE));
		row.put("maxDrawdown", drawdown);
		row.put("fillRate", attempts == 0 ? null : DailySelectionEngine.divide(BigDecimal.valueOf(fills), attempts));
		row.put("winRate", trips.isEmpty() ? null : DailySelectionEngine.divide(BigDecimal.valueOf(
				trips.stream().filter(trip -> trip.pnl.signum() > 0).count()), trips.size()));
		row.put("turnover", money(turnover));
		row.put("attempts", attempts);
		row.put("fills", fills);
		row.put("cashDays", cashDays);
		row.put("openPositions", positions.size());
		row.put("realized", money(trips.stream().map(RoundTrip::getPnl).reduce(ZERO, BigDecimal::add)));
		row.put("outcomes", outcomes);
		row.put("curve", curve);
		return row;
	}

	List<RoundTrip> trips() {
		return List.copyOf(trips);
	}

	private void cancel(Order order, LocalDate day, LocalDateTime time, String reason, List<BacktestFillEntity> events) {
		event(order, time, "BUY", reason, 0, null, null, null, null, Math.max(0, order.remaining), "ORDER_CANCEL", events);
		order.remaining = 0;
	}

	private void execution(Order order, Offer offer, String side, String reason, long quantity, BigDecimal price, BigDecimal fee,
			BigDecimal adjustment, long requested, List<BacktestFillEntity> events) {
		event(order, offer.at, side, reason, quantity, price, fee, adjustment, Objects.toString(offer.record, null),
				requested, offer.source, events);
	}

	private void event(Order order, LocalDateTime at, String side, String reason, long quantity, BigDecimal price, BigDecimal fee,
			BigDecimal adjustment, String record, long requested, String source, List<BacktestFillEntity> events) {
		outcomes.merge(reason == null ? "FILLED" : reason, 1, Integer::sum);
		if (!"ACTION".equals(side) && !"NO_ORDER".equals(source) && !"ORDER_CANCEL".equals(source)) {
			attempts++;
			if (quantity > 0) fills++;
		}
		if (!write) return;
		BacktestFillEntity row = new BacktestFillEntity();
		row.setRunId(run.getId());
		row.setAttempt(run.getAttempt());
		row.setRunGroup(group.name());
		row.setStockCode(order.code);
		row.setSignalDate(order.selection.date);
		row.setTradeDate(at.toLocalDate());
		row.setSide(side);
		row.setReason(reason);
		row.setQuantity(quantity);
		row.setPrice(price);
		row.setFee(fee);
		row.setAdjustment(adjustment);
		row.setSnapshotId(order.selection.snapshotId);
		if (record != null && "DAILY_OPEN_ASSUMPTION".equals(source)) row.setBarRecordId(Long.parseLong(record));
		ObjectNode trace = mapper.createObjectNode().put("executionAt",
				at.atZone(com.mx.nqboard.factor.utils.FactorTime.SHANGHAI).toOffsetDateTime().toString())
				.put("source", source).put("sourceRecordId", record).put("requestedQuantity", requested)
				.put("cashAfter", money(cash)).put("plannedExit", order.selection.exit.toString());
		if (order.decision != null) {
			trace.put("ruleSignalId", order.decision.getSignalId()).put("agentJobId", order.decision.getAgentId())
					.put("workflowRunId", order.decision.getWorkflowRunId())
					.put("decisionMinute", Objects.toString(order.decision.getTrigger(), null));
		}
		row.setReplayTrace(trace.toString());
		events.add(row);
	}

	private static ReplayMarketTape.Bar bar(Map<String, NavigableMap<LocalDateTime, ReplayMarketTape.Bar>> values,
			String code, LocalDateTime minute) {
		return values.containsKey(code) ? values.get(code).get(minute) : null;
	}

	private static long lot(BigDecimal quantity) {
		return quantity.divide(LOT, 0, RoundingMode.DOWN).multiply(LOT).longValue();
	}

	private static BigDecimal money(BigDecimal number) {
		return number.setScale(2, RoundingMode.HALF_UP);
	}

	@Value
	static class Selection {
		LocalDate date;
		LocalDate exit;
		long snapshotId;
		DailySelectionEngine.Result ranks;
		Map<String, DailySelectionEngine.Rank> byCode;

		static Selection of(LocalDate date, LocalDate exit, long snapshotId, DailySelectionEngine.Result ranks) {
			return new Selection(date, exit, snapshotId, ranks, ranks.getRanks().stream()
					.filter(rank -> "STOCK".equals(rank.getKind()))
					.collect(Collectors.toMap(DailySelectionEngine.Rank::getCode, Function.identity())));
		}
	}

	@Value
	static class RoundTrip {
		LocalDate decisionDate;
		LocalDate exitDate;
		String gate;
		String sector;
		Integer rank;
		BigDecimal pnl;
		BigDecimal cost;
	}

	private static final class Order {
		final Selection selection;
		final String code;
		final BigDecimal dailyLiquidity;
		final ReplayMarketTape.Decision decision;
		BigDecimal budget;
		long remaining = -1;
		boolean sawExecutionBar;
		List<LocalDateTime> window = List.of();

		Order(Selection selection, String code, BigDecimal budget, BigDecimal dailyLiquidity, ReplayMarketTape.Decision decision) {
			this.selection = selection;
			this.code = code;
			this.budget = budget;
			this.dailyLiquidity = dailyLiquidity;
			this.decision = decision;
		}
	}

	private static final class Position {
		final Order order;
		final LocalDate acquired;
		final Map<LocalDate, Long> bonus = new HashMap<>();
		BigDecimal factor;
		BigDecimal mark;
		BigDecimal factorMultiplier = ONE;
		BigDecimal cost = ZERO;
		BigDecimal proceeds = ZERO;
		BigDecimal distributions = ZERO;
		long available;

		Position(Order order, LocalDate acquired, BigDecimal factor, BigDecimal mark) {
			this.order = order;
			this.factor = factor;
			this.mark = mark;
			this.acquired = acquired;
		}

		long totalShares() {
			return available + bonus.values().stream().mapToLong(Long::longValue).sum();
		}
	}

	@Value
	private static class Offer {
		LocalDateTime at;
		BigDecimal price;
		String reason;
		Long record;
		String source;
	}

}
