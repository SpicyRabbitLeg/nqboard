package com.mx.nqboard.factor.api.vo;

import java.time.LocalDate;
import java.util.List;
import com.mx.nqboard.factor.api.enums.BacktestGroupEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "日频策略及数据覆盖选项")
public class ResearchOptionsVO {

	@Schema(description = "股票池版本")
	String stockPool;

	@Schema(description = "策略版本")
	String strategyVersion;

	@Schema(description = "成本模型版本")
	String costModel;

	@Schema(description = "本地最早快照日期")
	LocalDate firstSnapshot;

	@Schema(description = "本地最近快照日期")
	LocalDate lastSnapshot;

	@Schema(description = "可用对照组")
	List<BacktestGroupEnum> groups;

}
