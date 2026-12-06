package com.mx.nqboard.factor.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.factor.api.dto.BackfillDTO;
import com.mx.nqboard.factor.api.dto.IngestQueryDTO;
import com.mx.nqboard.factor.api.entity.IngestBatchEntity;
import com.mx.nqboard.factor.api.entity.IngestGapEntity;
import com.mx.nqboard.factor.api.vo.IngestBatchVO;
import com.mx.nqboard.factor.api.vo.IngestGapVO;
import com.mx.nqboard.factor.api.vo.RunIdVO;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
public interface FactorIngestService {

	RunIdVO submitClose(LocalDate tradeDate);

	RunIdVO backfill(String caller, BackfillDTO request);

	Page<IngestBatchVO> page(Page<IngestBatchEntity> page, IngestQueryDTO query);

	IngestBatchVO detail(long batchId);

	Page<IngestGapVO> gaps(Page<IngestGapEntity> page, long batchId);

}
