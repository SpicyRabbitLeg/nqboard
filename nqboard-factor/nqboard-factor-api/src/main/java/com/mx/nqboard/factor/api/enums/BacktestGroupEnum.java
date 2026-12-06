package com.mx.nqboard.factor.api.enums;

/**
 * @author SpicyRabbitLeg
 */
public enum BacktestGroupEnum {
	CANDIDATE, NEAR_MISS, UNIVERSE_EQUAL, MINUTE_RULE, AGENT_REVIEW;

	public boolean usesMinutes() {
		return this == MINUTE_RULE || this == AGENT_REVIEW;
	}
}
