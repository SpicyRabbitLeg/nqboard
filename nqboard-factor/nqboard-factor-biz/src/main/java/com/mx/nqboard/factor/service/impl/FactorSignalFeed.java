package com.mx.nqboard.factor.service.impl;

import com.mx.nqboard.factor.api.entity.SignalChangeEntity;
import com.mx.nqboard.factor.api.entity.SignalStreamEntity;
import com.mx.nqboard.factor.mapper.SignalChangeMapper;
import com.mx.nqboard.factor.mapper.SignalStreamMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;

/**
 * @author SpicyRabbitLeg
 */
@Component
@RequiredArgsConstructor
public class FactorSignalFeed {

	private final SignalStreamMapper stream;
	private final SignalChangeMapper changes;

	@Transactional(propagation = Propagation.MANDATORY)
	public void append(long signalId, String status, String type, LocalDateTime time) {
		// Hold the singleton lock until commit so cursor order matches publication order.
		if (stream.selectOne(lambdaQuery(SignalStreamEntity.class).select(SignalStreamEntity::getId)
				.eq(SignalStreamEntity::getId, 1L).last("FOR UPDATE")) == null) {
			throw new IllegalStateException("Factor signal stream lock row is missing");
		}
		SignalChangeEntity change = new SignalChangeEntity();
		change.setSignalId(signalId);
		change.setChangedAt(time);
		change.setChangeType(type);
		change.setStatus(status);
		changes.insert(change);
	}

}
