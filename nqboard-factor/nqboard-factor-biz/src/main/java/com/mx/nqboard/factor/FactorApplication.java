package com.mx.nqboard.factor;

import com.mx.nqboard.common.feign.annotation.EnableNqBoardFeignClients;
import com.mx.nqboard.common.security.annotation.EnableNqBoardResourceServer;
import com.mx.nqboard.common.swagger.annotation.EnableNqBoardDoc;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Profile;

/**
 * @author SpicyRabbitLeg
 */
@Profile("factor-cloud")
@SpringBootApplication
@EnableNqBoardFeignClients
@EnableNqBoardResourceServer
@EnableNqBoardDoc("factor")
public class FactorApplication {

	public static void main(String[] args) {
		SpringApplication application = new SpringApplication(FactorApplication.class);
		application.setAdditionalProfiles("factor-cloud");
		application.run(args);
	}

}
