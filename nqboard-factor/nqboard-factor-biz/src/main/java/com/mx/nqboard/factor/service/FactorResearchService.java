package com.mx.nqboard.factor.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.factor.api.dto.DailyBacktestDTO;
import com.mx.nqboard.factor.api.entity.BacktestFillEntity;
import com.mx.nqboard.factor.api.entity.BacktestRunEntity;
import com.mx.nqboard.factor.api.entity.RankItemEntity;
import com.mx.nqboard.factor.api.entity.SelectionRunEntity;
import com.mx.nqboard.factor.api.vo.BacktestFillVO;
import com.mx.nqboard.factor.api.vo.BacktestRunVO;
import com.mx.nqboard.factor.api.vo.RankItemVO;
import com.mx.nqboard.factor.api.vo.ResearchOptionsVO;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import com.mx.nqboard.factor.api.vo.SelectionRunVO;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
public interface FactorResearchService {
	Page<SelectionRunVO> selections(Page<SelectionRunEntity> page, LocalDate targetDate);
	SelectionRunVO selection(long id);
	Page<RankItemVO> ranking(Page<RankItemEntity> page, long id, String kind, String status, String sector);
	ResearchOptionsVO options();
	RunIdVO submit(DailyBacktestDTO request, String caller);
	Page<BacktestRunVO> backtests(Page<BacktestRunEntity> page);
	BacktestRunVO backtest(long id);
	Page<BacktestFillVO> fills(Page<BacktestFillEntity> page, long id, String group, String stock);
}
