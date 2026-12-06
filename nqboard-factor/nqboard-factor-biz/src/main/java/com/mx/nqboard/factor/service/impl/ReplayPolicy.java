package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.factor.api.dto.DailyBacktestDTO;
import lombok.Value;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;

@Value
class ReplayPolicy {

	static final String COST_MODEL = "CN_A_REPLAY_V2";
	static final BigDecimal PRIOR_LIQUIDITY = new BigDecimal("0.01");
	static final int UNWIND_DAYS = 40;
	static final int ENTRY_MINUTES = 5;

	BigDecimal participationRate;
	BigDecimal commissionRate;
	BigDecimal minimumCommission;
	BigDecimal slippageRate;
	String validationStartDate;
	String outOfSampleStartDate;

	static boolean explicitlyRequested(DailyBacktestDTO request) {
		return request.getParticipationRate() != null || request.getCommissionRate() != null
				|| request.getMinimumCommission() != null || request.getSlippageRate() != null
				|| request.getValidationStartDate() != null || request.getOutOfSampleStartDate() != null;
	}

	static ReplayPolicy fromRequest(DailyBacktestDTO request) {
		LocalDate validation = request.getValidationStartDate();
		LocalDate sample = request.getOutOfSampleStartDate();
		if ((validation == null) != (sample == null) || validation != null
				&& (!validation.isAfter(request.getStartDate()) || !sample.isAfter(validation) || sample.isAfter(request.getEndDate()))) {
			throw new CheckedException("验证区间和样本外区间须按时间顺序位于回测区间内");
		}
		return new ReplayPolicy(value(request.getParticipationRate(), "0.10"), value(request.getCommissionRate(), "0.00025"),
				value(request.getMinimumCommission(), "5"), value(request.getSlippageRate(), "0.0005"),
				Objects.toString(validation, null), Objects.toString(sample, null));
	}

	static ReplayPolicy stored(JsonNode json) {
		return new ReplayPolicy(json.path("participationRate").decimalValue(), json.path("commissionRate").decimalValue(),
				json.path("minimumCommission").decimalValue(), json.path("slippageRate").decimalValue(),
				json.path("validationStartDate").asText(null), json.path("outOfSampleStartDate").asText(null));
	}

	Map<String, Object> assumptions() {
		return Map.of("commissionRate", commissionRate, "minimumCommission", minimumCommission, "slippageRate", slippageRate,
				"participationRate", participationRate, "maxFractionOfPriorAverageAmount", PRIOR_LIQUIDITY,
				"maxUnwindCalendarDays", UNWIND_DAYS, "entryMinutes", ENTRY_MINUTES, "lot", 100,
				"adjustment", "CASH_AND_SHARE_ACTIONS_WITH_FACTOR_FALLBACK", "feesByTradeDate", true);
	}

	private static BigDecimal value(BigDecimal number, String defaultValue) {
		return (number == null ? new BigDecimal(defaultValue) : number).stripTrailingZeros();
	}

}
