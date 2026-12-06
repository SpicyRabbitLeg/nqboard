package com.mx.nqboard.factor.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.factor.api.dto.IntradayQueryDTO;
import com.mx.nqboard.factor.api.dto.ScenarioCardQueryDTO;
import com.mx.nqboard.factor.api.entity.RuleSignalEntity;
import com.mx.nqboard.factor.api.entity.ScenarioCardEntity;
import com.mx.nqboard.factor.api.vo.IntradayDayVO;
import com.mx.nqboard.factor.api.vo.RuleSignalVO;
import com.mx.nqboard.factor.api.vo.ScenarioCardVO;
import com.mx.nqboard.factor.api.vo.SignalChangesVO;

import java.time.LocalDate;

/**
 * @author SpicyRabbitLeg
 */
public interface FactorIntradayQueryService {

	Page<ScenarioCardVO> cards(Page<ScenarioCardEntity> page, ScenarioCardQueryDTO query);

	ScenarioCardVO card(long id, Integer version);

	IntradayDayVO status(LocalDate date);

	Page<RuleSignalVO> signals(Page<RuleSignalEntity> page, IntradayQueryDTO query);

	RuleSignalVO signal(long id);

	SignalChangesVO changes(long afterCursor, int limit);

}
