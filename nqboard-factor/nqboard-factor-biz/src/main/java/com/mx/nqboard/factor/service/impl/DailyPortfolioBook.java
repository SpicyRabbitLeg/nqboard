package com.mx.nqboard.factor.service.impl;

import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import lombok.Value;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.mx.nqboard.factor.service.impl.DailyResearchInputs.positive;
import static com.mx.nqboard.factor.service.impl.DailyResearchInputs.validLimits;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;

/**
 * @author SpicyRabbitLeg
 */
class DailyPortfolioBook {

	static final String COST_MODEL = "CN_A_DAILY_V1";
	private static final MathContext PRECISION = MathContext.DECIMAL64;
	private static final BigDecimal COMMISSION = new BigDecimal("0.00025");
	private static final BigDecimal MIN_COMMISSION = new BigDecimal("5");
	private static final BigDecimal SLIPPAGE = new BigDecimal("0.0005");
	private static final BigDecimal MAX_PRIOR_AMOUNT_FRACTION = new BigDecimal("0.01");
	private static final BigDecimal LOT = new BigDecimal("100");
	private static final LocalDate TRANSFER_CHANGE = LocalDate.of(2022, 4, 29);
	private static final LocalDate STAMP_CHANGE = LocalDate.of(2023, 8, 28);

	private final BacktestRunEntity run;
	private final BacktestGroupEnum group;
	private final boolean net;
	private final Map<String, Position> positions = new LinkedHashMap<>();
	private final List<Map<String, Object>> curve = new ArrayList<>();
	private BigDecimal cash;
	private BigDecimal peak;
	private BigDecimal turnover = ZERO;
	private BigDecimal maxDrawdown = ZERO;
	private int attempts;
	private int filled;
	private int exits;
	private int wins;
	private int cashDays;

	DailyPortfolioBook(BacktestRunEntity run, BacktestGroupEnum group, boolean net) {
		this.run = run;
		this.group = group;
		this.net = net;
		this.cash = run.getInitialCash();
		this.peak = cash;
	}

	void tick(LocalDate date, DailyResearchInputs.TradeDay data, Signal signal, List<BacktestFillEntity> events) {
		sellDue(date, data, events);
		if (signal != null && !signal.getSelection().getSelected().isEmpty()) {
			buy(date, data, signal, events);
		}
		positions.forEach((code, position) -> {
			FactorDailyDataStore.Bar bar = data.getBars().get(code);
			BigDecimal factor = data.factor(code);
			if (bar != null && positive(bar.getClose()) && positive(factor)) {
				position.mark = bar.getClose();
				position.factor = factor;
			}
		});
		BigDecimal equity = equity();
		peak = peak.max(equity);
		maxDrawdown = maxDrawdown.max(ONE.subtract(equity.divide(peak, PRECISION)));
		if (positions.isEmpty() && data.isComplete()) cashDays++;
		curve.add(Map.of("date", date.toString(), "equity", money(equity), "netValue",
				equity.divide(run.getInitialCash(), 8, RoundingMode.HALF_UP), "cash", money(cash),
				"dataComplete", data.isComplete()));
	}

	private void buy(LocalDate date, DailyResearchInputs.TradeDay data, Signal signal, List<BacktestFillEntity> events) {
		DailySelectionEngine.Result selection = signal.getSelection();
		List<String> symbols = switch (group) {
			case CANDIDATE, MINUTE_RULE, AGENT_REVIEW -> selection.getSelected();
			case NEAR_MISS -> selection.getNearMiss();
			case UNIVERSE_EQUAL -> selection.getUniverse();
		};
		BigDecimal slot = equity().divide(BigDecimal.valueOf(selection.getCapacity()), PRECISION);
		BigDecimal target = group == BacktestGroupEnum.UNIVERSE_EQUAL && !symbols.isEmpty()
				? DailySelectionEngine.divide(slot.multiply(BigDecimal.valueOf(selection.getSelected().size())), symbols.size())
				: slot;
		Map<String, BigDecimal> knownLiquidity = new LinkedHashMap<>();
		if (net) {
			for (DailySelectionEngine.Rank rank : selection.getRanks()) {
				Object averageAmount = rank.getDetail().get("averageAmount");
				if ("STOCK".equals(rank.getKind()) && averageAmount instanceof BigDecimal) {
					knownLiquidity.put(rank.getCode(),
							((BigDecimal) averageAmount).multiply(MAX_PRIOR_AMOUNT_FRACTION));
				}
			}
		}
		for (String code : symbols) {
			FactorDailyDataStore.Bar bar = data.getBars().get(code);
			String reason = rejection(data, code, bar, true);
			if (reason == null && positions.containsKey(code)) {
				reason = "POSITION_ALREADY_OPEN";
			}
			if (reason != null) {
				log(events, signal, date, code, "BUY", reason, ZERO, null, null, null, bar);
				continue;
			}
			BigDecimal price = price(bar.getOpen(), true);
			if (price.compareTo(data.upper(code)) >= 0) {
				log(events, signal, date, code, "BUY", "BUY_LIMIT_UP", ZERO, null, null, null, bar);
				continue;
			}
			BigDecimal budget = target.min(cash).max(ZERO);
			if (net) {
				budget = budget.min(knownLiquidity.getOrDefault(code, ZERO));
			}
			BigDecimal quantity = net ? budget.divide(price.multiply(LOT), 0, RoundingMode.DOWN).multiply(LOT)
					: budget.divide(price, 12, RoundingMode.DOWN);
			BigDecimal amount = price.multiply(quantity);
			BigDecimal fee = fee(date, amount, false);
			while (quantity.signum() > 0 && amount.add(fee).compareTo(budget) > 0) {
				quantity = quantity.subtract(LOT);
				amount = price.multiply(quantity);
				fee = fee(date, amount, false);
			}
			if (quantity.signum() <= 0) {
				log(events, signal, date, code, "BUY", "INSUFFICIENT_CASH_OR_LOT", ZERO, null, null, null, bar);
				continue;
			}
			cash = cash.subtract(amount).subtract(fee);
			turnover = turnover.add(amount);
			Signal origin = new Signal(signal.getDate(), signal.getExit(), signal.getSnapshotId(), null);
			positions.put(code, new Position(origin, quantity, amount.add(fee), data.factor(code), price));
			log(events, signal, date, code, "BUY", null, quantity, price, fee, ZERO, bar);
		}
	}

	private void sellDue(LocalDate date, DailyResearchInputs.TradeDay data, List<BacktestFillEntity> events) {
		Iterator<Map.Entry<String, Position>> entries = positions.entrySet().iterator();
		while (entries.hasNext()) {
			Map.Entry<String, Position> entry = entries.next();
			Position position = entry.getValue();
			if (date.isBefore(position.signal.getExit())) {
				continue;
			}
			String code = entry.getKey();
			var bar = data.getBars().get(code);
			String reason = rejection(data, code, bar, false);
			BigDecimal price = reason == null ? price(bar.getOpen(), false) : null;
			if (reason == null && price.compareTo(data.lower(code)) <= 0) {
				reason = "SELL_LIMIT_DOWN";
			}
			if (reason != null) {
				log(events, position.signal, date, code, "SELL", reason, ZERO, null, null, null, bar);
				continue;
			}
			BigDecimal amount = price.multiply(position.quantity);
			BigDecimal fee = fee(date, amount, true);
			// 日频版使用复权因子, 在退出时计入等价经济权益。
			BigDecimal adjustment = money(amount.multiply(data.factor(code).divide(position.entryFactor, PRECISION)
					.subtract(ONE)));
			BigDecimal proceeds = amount.add(adjustment).subtract(fee);
			cash = cash.add(proceeds);
			turnover = turnover.add(amount);
			exits++;
			if (proceeds.compareTo(position.cost) > 0) wins++;
			log(events, position.signal, date, code, "SELL", null, position.quantity, price, fee, adjustment, bar);
			entries.remove();
		}
	}

	private String rejection(DailyResearchInputs.TradeDay day, String code,
							 FactorDailyDataStore.Bar bar, boolean buy) {
		if (!day.isComplete()) return "MARKET_DATA_MISSING";
		if (bar == null || !positive(bar.getOpen())) return "NO_OPEN_PRICE_OR_SUSPENDED";
		BigDecimal upper = day.upper(code);
		BigDecimal lower = day.lower(code);
		if (!validLimits(upper, lower)) return "PRICE_LIMIT_UNAVAILABLE";
		if (!positive(day.factor(code))) return "ADJUSTMENT_UNAVAILABLE";
		if (buy && bar.getOpen().compareTo(upper) >= 0) return "BUY_LIMIT_UP";
		if (!buy && bar.getOpen().compareTo(lower) <= 0) return "SELL_LIMIT_DOWN";
		return null;
	}

	private BigDecimal price(BigDecimal open, boolean buy) {
		if (!net) return open;
		return open.multiply(buy ? ONE.add(SLIPPAGE) : ONE.subtract(SLIPPAGE)).setScale(8, RoundingMode.HALF_UP);
	}

	private BigDecimal fee(LocalDate date, BigDecimal amount, boolean sell) {
		if (!net || amount.signum() <= 0) return ZERO;
		BigDecimal transfer = amount.multiply(date.isBefore(TRANSFER_CHANGE) ? new BigDecimal("0.00002") : new BigDecimal("0.00001"));
		BigDecimal tax = sell ? amount.multiply(date.isBefore(STAMP_CHANGE) ? new BigDecimal("0.001") : new BigDecimal("0.0005")) : ZERO;
		return money(amount.multiply(COMMISSION).max(MIN_COMMISSION).add(transfer).add(tax));
	}

	private void log(List<BacktestFillEntity> events, Signal signal, LocalDate date, String code, String side,
					 String reason, BigDecimal quantity, BigDecimal price, BigDecimal fee, BigDecimal adjustment,
					 FactorDailyDataStore.Bar bar) {
		attempts++;
		if (reason == null) filled++;
		if (!net) return;
		BacktestFillEntity row = new BacktestFillEntity();
		row.setRunId(run.getId());
		row.setAttempt(run.getAttempt());
		row.setRunGroup(group.name());
		row.setStockCode(code);
		row.setSignalDate(signal.getDate());
		row.setTradeDate(date);
		row.setSide(side);
		row.setReason(reason);
		row.setQuantity(quantity.longValueExact());
		row.setPrice(price);
		row.setFee(fee);
		row.setAdjustment(adjustment);
		row.setSnapshotId(signal.getSnapshotId());
		row.setBarRecordId(bar == null ? null : bar.getId());
		events.add(row);
	}

	private BigDecimal equity() {
		BigDecimal value = cash;
		for (Position position : positions.values()) {
			value = value.add(position.quantity.multiply(position.mark)
					.multiply(position.factor.divide(position.entryFactor, PRECISION)));
		}
		return value;
	}

	private static BigDecimal money(BigDecimal amount) {
		return amount.setScale(2, RoundingMode.HALF_UP);
	}

	boolean hasOpenPositions() {
		return !positions.isEmpty();
	}

	BigDecimal returnRate() {
		return equity().divide(run.getInitialCash(), 8, RoundingMode.HALF_UP).subtract(ONE);
	}

	Map<String, Object> report() {
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("returnRate", returnRate());
		summary.put("maxDrawdown", maxDrawdown);
		summary.put("fillRate", attempts == 0 ? null : DailySelectionEngine.divide(BigDecimal.valueOf(filled), attempts));
		summary.put("winRate", exits == 0 ? null : DailySelectionEngine.divide(BigDecimal.valueOf(wins), exits));
		summary.put("turnover", money(turnover));
		summary.put("attempts", attempts);
		summary.put("fills", filled);
		summary.put("cashDays", cashDays);
		summary.put("openPositions", positions.size());
		summary.put("curve", curve);
		return summary;
	}

	@Value
	static class Signal {
		LocalDate date;
		LocalDate exit;
		long snapshotId;
		DailySelectionEngine.Result selection;
	}

	private static class Position {
		private final Signal signal;
		private final BigDecimal quantity;
		private final BigDecimal cost;
		private final BigDecimal entryFactor;
		private BigDecimal mark;
		private BigDecimal factor;

		private Position(Signal signal, BigDecimal quantity, BigDecimal cost, BigDecimal entryFactor, BigDecimal mark) {
			this.signal = signal;
			this.quantity = quantity;
			this.cost = cost;
			this.entryFactor = entryFactor;
			this.factor = entryFactor;
			this.mark = mark;
		}
	}

}
