package com.mx.nqboard.factor.service;

import com.mx.nqboard.factor.api.dto.ReplayMinuteBackfillDTO;
import com.mx.nqboard.factor.api.vo.ReplayMinuteBackfillVO;

public interface ReplayMinuteArchiveService {

	ReplayMinuteBackfillVO archive(ReplayMinuteBackfillDTO request);

}
