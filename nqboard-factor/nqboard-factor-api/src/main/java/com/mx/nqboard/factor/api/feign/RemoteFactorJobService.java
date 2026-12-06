package com.mx.nqboard.factor.api.feign;

import com.mx.nqboard.common.core.constant.SecurityConstants;
import com.mx.nqboard.common.core.constant.ServiceNameConstants;
import com.mx.nqboard.common.core.util.R;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * @author SpicyRabbitLeg
 */
@FeignClient(contextId = "remoteFactorJobService", value = ServiceNameConstants.FACTOR_SERVICE)
public interface RemoteFactorJobService {

	@PostMapping("/internal/jobs/close-ingest")
	R<RunIdVO> submitClose(@RequestParam("tradeDate") String tradeDate,
						  @RequestHeader(SecurityConstants.FROM) String from);

}
