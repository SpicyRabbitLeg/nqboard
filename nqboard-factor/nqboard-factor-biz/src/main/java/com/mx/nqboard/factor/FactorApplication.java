package com.mx.nqboard.factor;

import com.mx.nqboard.common.feign.annotation.EnableNqBoardFeignClients;
import com.mx.nqboard.common.security.annotation.EnableNqBoardResourceServer;
import com.mx.nqboard.common.swagger.annotation.EnableNqBoardDoc;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;

/**
 * 因子管理模块
 *
 * @author SpicyRabbitLeg
 * @date 2026/10/17
 */
@EnableNqBoardDoc(value = "factor")
@EnableNqBoardFeignClients
@EnableNqBoardResourceServer
@EnableDiscoveryClient
@SpringBootApplication
public class FactorApplication {

	public static void main(String[] args) {
		SpringApplication.run(FactorApplication.class, args);
	}

}
