package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;
import java.time.LocalDate;
import java.util.List;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "剧本查询结果")
public class ScenarioCardVO {

	@Schema(description = "剧本 ID")
	String cardId;
	@Schema(description = "候选池运行 ID")
	String selectionRunId;
	@Schema(description = "收盘快照 ID")
	String snapshotId;
	@Schema(description = "选股日 D")
	LocalDate selectionDate;
	@Schema(description = "目标交易日 T")
	LocalDate targetDate;
	@Schema(description = "证券代码")
	String stockCode;
	@Schema(description = "证券名称")
	String stockName;
	@Schema(description = "申万主行业代码")
	String sectorCode;
	@Schema(description = "当前剧本状态")
	String status;
	@Schema(description = "当前版本号")
	Integer activeVersion;
	@Schema(description = "冻结的选股因子、基准、同行名单及规则")
	JsonNode plan;
	@Schema(description = "全部归档版本，按版本号正序")
	List<ScenarioVersionVO> versions;
	@Schema(description = "指定版本或当前版本")
	ScenarioVersionVO version;

}
