package com.mx.nqboard.factor.api.vo;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.enums.IngestStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * @author SpicyRabbitLeg
 */
@Value
@Schema(description = "因子采集批次")
public class IngestBatchVO {

	@Schema(description = "采集批次 ID，与提交接口返回的运行号相同")
	String id;

	@Schema(description = "批次提交时指定的数据集")
	IngestDataset dataset;

	@Schema(description = "批次级数据来源编码，实际使用的数据来源见分片详情", example = "TUSHARE")
	String source;

	@Schema(description = "批次覆盖的开始日期，包含当天")
	LocalDate startDate;

	@Schema(description = "批次覆盖的结束日期，包含当天")
	LocalDate endDate;

	@Schema(description = "批次状态，包括待采集、采集中、待补采、已就绪、已跳过和失败")
	IngestStatus status;

	@Schema(description = "按分片汇总的应到记录数")
	Integer expectedCount;

	@Schema(description = "按分片汇总的实到记录数")
	Integer receivedCount;

	@Schema(description = "按分片汇总的停牌核销记录数")
	Integer suspendedCount;

	@Schema(description = "按分片汇总的缺口记录数")
	Integer gapCount;

	@Schema(description = "批次关联的最近一个收盘快照 ID，未发布时为空")
	String snapshotId;

	@Schema(description = "批次最近更新时间，带时区偏移")
	OffsetDateTime updatedAt;

	@Schema(description = "批次级异常或缺口摘要，无提示时为空")
	String error;

	@Schema(description = "采集分片明细，批次列表接口返回空数组")
	List<SliceVO> slices;

	@JsonCreator
	public IngestBatchVO(@JsonProperty("id") String id,
						 @JsonProperty("dataset") IngestDataset dataset,
						 @JsonProperty("source") String source,
						 @JsonProperty("startDate") LocalDate startDate,
						 @JsonProperty("endDate") LocalDate endDate,
						 @JsonProperty("status") IngestStatus status,
						 @JsonProperty("expectedCount") Integer expectedCount,
						 @JsonProperty("receivedCount") Integer receivedCount,
						 @JsonProperty("suspendedCount") Integer suspendedCount,
						 @JsonProperty("gapCount") Integer gapCount,
						 @JsonProperty("snapshotId") String snapshotId,
						 @JsonProperty("updatedAt") OffsetDateTime updatedAt,
						 @JsonProperty("error") String error,
						 @JsonProperty("slices") List<SliceVO> slices) {
		this.id = id;
		this.dataset = dataset;
		this.source = source;
		this.startDate = startDate;
		this.endDate = endDate;
		this.status = status;
		this.expectedCount = expectedCount;
		this.receivedCount = receivedCount;
		this.suspendedCount = suspendedCount;
		this.gapCount = gapCount;
		this.snapshotId = snapshotId;
		this.updatedAt = updatedAt;
		this.error = error;
		this.slices = slices;
	}

	@Value
	@Schema(description = "采集批次按交易日和数据集划分的分片")
	public static class SliceVO {

		@Schema(description = "采集分片 ID")
		String id;

		@Schema(description = "分片所属的交易日")
		LocalDate tradeDate;

		@Schema(description = "分片采集的数据集")
		IngestDataset dataset;

		@Schema(description = "分片实际使用的数据来源编码", example = "TUSHARE_SW2021")
		String source;

		@Schema(description = "覆盖状态，COMPLETE 表示完整，RECONSTRUCTED 表示历史重建，PARTIAL 表示存在缺口")
		String coverage;

		@Schema(description = "当前分片应到记录数")
		Integer expectedCount;

		@Schema(description = "当前分片实到记录数")
		Integer receivedCount;

		@Schema(description = "当前分片停牌核销记录数")
		Integer suspendedCount;

		@Schema(description = "当前分片缺口记录数")
		Integer gapCount;

		@Schema(description = "分片数据校验后可读取的时间，带时区偏移")
		OffsetDateTime availableAt;

		@Schema(description = "分片级异常或数据来源提示，无提示时为空")
		String error;

		@JsonCreator
		public SliceVO(@JsonProperty("id") String id,
					   @JsonProperty("tradeDate") LocalDate tradeDate,
					   @JsonProperty("dataset") IngestDataset dataset,
					   @JsonProperty("source") String source,
					   @JsonProperty("coverage") String coverage,
					   @JsonProperty("expectedCount") Integer expectedCount,
					   @JsonProperty("receivedCount") Integer receivedCount,
					   @JsonProperty("suspendedCount") Integer suspendedCount,
					   @JsonProperty("gapCount") Integer gapCount,
					   @JsonProperty("availableAt") OffsetDateTime availableAt,
					   @JsonProperty("error") String error) {
			this.id = id;
			this.tradeDate = tradeDate;
			this.dataset = dataset;
			this.source = source;
			this.coverage = coverage;
			this.expectedCount = expectedCount;
			this.receivedCount = receivedCount;
			this.suspendedCount = suspendedCount;
			this.gapCount = gapCount;
			this.availableAt = availableAt;
			this.error = error;
		}

	}

}
