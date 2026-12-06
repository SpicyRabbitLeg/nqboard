package com.mx.nqboard.factor.service;

import com.mx.nqboard.factor.api.dto.ResearchDailyDTO;
import com.mx.nqboard.factor.api.dto.ResearchMinutesDTO;
import com.mx.nqboard.factor.api.dto.ResearchSelectionDTO;
import com.mx.nqboard.factor.api.dto.ResearchNoticesDTO;
import com.mx.nqboard.factor.api.vo.ResearchQueryVO;

public interface FactorResearchToolService {

	ResearchQueryVO daily(ResearchDailyDTO request);

	ResearchQueryVO minutes(ResearchMinutesDTO request);

	ResearchQueryVO selection(ResearchSelectionDTO request);

	ResearchQueryVO notices(ResearchNoticesDTO request);

}
