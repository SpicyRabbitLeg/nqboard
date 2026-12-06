package com.mx.nqboard.factor.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.time.Duration;
import java.util.List;

/**
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@Component
@Validated
@ConfigurationProperties("factor.ingest")
public class FactorIngestProperties {

	private URI tushareUrl = URI.create("https://api.tushare.pro");

	private String tushareToken;

	@Min(1)
	@Max(60)
	private int requestTimeoutSeconds = 12;

	@Min(1)
	@Max(600)
	private int requestsPerMinute = 120;

	@Min(1)
	@Max(366)
	private int maxBackfillDays = 31;

	private List<String> benchmarks = List.of("000001.SH");

	private boolean nameHistoryFallback = true;

	public Duration requestTimeout() {
		return Duration.ofSeconds(requestTimeoutSeconds);
	}

}
