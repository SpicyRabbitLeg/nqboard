package com.mx.nqboard.factor.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "factor.research-tools")
public class FactorResearchToolProperties {

	private boolean enabled;
	private String key;

}
