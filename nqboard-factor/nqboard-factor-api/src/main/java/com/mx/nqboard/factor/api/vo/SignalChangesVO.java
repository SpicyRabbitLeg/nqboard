package com.mx.nqboard.factor.api.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;
import java.util.List;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "按游标正序的变更查询结果")
public class SignalChangesVO {

	@Schema(description = "按游标正序的变更")
	List<SignalChangeVO> items;
	@Schema(description = "下一次请求应传入的游标")
	String nextCursor;
	@Schema(description = "当前游标后是否还有变更")
	boolean hasMore;

}
