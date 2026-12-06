package com.mx.nqboard.factor.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * @author SpicyRabbitLeg
 */
@Getter
@Setter
@Component
@Validated
@ConfigurationProperties(prefix = "factor.agent")
public class FactorAgentProperties {

	private boolean enabled;
	private String baseUrl;
	private String apiKey;
	@Size(max = 100)
	private String expectedWorkflowId;
	@NotBlank
	private String workflowVersion = "factor-review-v1";
	@NotBlank
	private String promptVersion = "factor-review-v1";
	@NotBlank
	private String modelId = "gpt-4o-mini";
	@DecimalMin("0.0")
	@DecimalMax("2.0")
	private double temperature = 0.1;
	@Min(1)
	@Max(120)
	private int requestTimeoutSeconds = 15;
	@Min(5)
	@Max(180)
	private int reviewTtlSeconds = 60;
	@Min(1)
	@Max(5)
	private int maxAttempts = 2;

}
