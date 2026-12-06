package com.mx.nqboard.factor.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Clock;

/**
 * @author SpicyRabbitLeg
 */
@Configuration
@EnableScheduling
public class FactorIngestConfiguration {

	@Bean
	@Qualifier("factorClock")
	public Clock factorClock() {
		return Clock.systemUTC();
	}

	@Bean
	public ThreadPoolTaskScheduler factorIngestScheduler() {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		scheduler.setThreadNamePrefix("factor-ingest-");
		return scheduler;
	}

	@Bean
	public ThreadPoolTaskScheduler factorResearchScheduler() {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		scheduler.setPoolSize(2);
		scheduler.setThreadNamePrefix("factor-research-");
		return scheduler;
	}

	@Bean
	public ThreadPoolTaskScheduler factorIntradayScheduler() {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		// Keep real-time polling available while the announcement and recovery requests are waiting on the provider.
		scheduler.setPoolSize(3);
		scheduler.setThreadNamePrefix("factor-intraday-");
		return scheduler;
	}

	@Bean
	public ThreadPoolTaskScheduler factorAgentScheduler() {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		// Card analysis, remote signal reviews, and local confirmation checks run independently.
		scheduler.setPoolSize(3);
		scheduler.setThreadNamePrefix("factor-agent-");
		return scheduler;
	}

}
