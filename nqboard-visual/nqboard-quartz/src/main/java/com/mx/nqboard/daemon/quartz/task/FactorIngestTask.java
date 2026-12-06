package com.mx.nqboard.daemon.quartz.task;

import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.common.core.constant.SecurityConstants;
import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.factor.api.feign.RemoteFactorJobService;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * @author SpicyRabbitLeg
 */
@Slf4j
@Component(FactorIngestTask.BEAN_NAME)
@RequiredArgsConstructor
public class FactorIngestTask {

	public static final String BEAN_NAME = "factorIngest";
	public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

	private final RemoteFactorJobService remote;

	public String closeIngest() {
		LocalDate tradeDate = LocalDate.now(ZONE);
		R<RunIdVO> result = remote.submitClose(tradeDate.toString(), SecurityConstants.FROM_IN);
		if (result == null || result.getData() == null) {
			throw new CheckedException("因子收盘任务提交失败");
		}
		String runId = result.getData().getRunId();
		log.info("因子收盘任务已提交，交易日 {}，运行号 {}", tradeDate, runId);
		return "runId=" + runId;
	}

}
