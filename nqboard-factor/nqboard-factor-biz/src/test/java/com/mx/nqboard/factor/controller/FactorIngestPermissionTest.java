package com.mx.nqboard.factor.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mx.nqboard.common.security.component.PermissionService;
import com.mx.nqboard.common.security.service.NqBoardUser;
import com.mx.nqboard.factor.api.dto.BackfillDTO;
import com.mx.nqboard.factor.api.dto.DailyBacktestDTO;
import com.mx.nqboard.factor.api.dto.IngestQueryDTO;
import com.mx.nqboard.factor.api.dto.IntradayQueryDTO;
import com.mx.nqboard.factor.api.dto.ScenarioCardQueryDTO;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.vo.RunIdVO;
import com.mx.nqboard.factor.api.vo.SignalChangesVO;
import com.mx.nqboard.factor.service.FactorIngestService;
import com.mx.nqboard.factor.service.FactorIntradayQueryService;
import com.mx.nqboard.factor.service.FactorResearchService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.annotation.AnnotationTemplateExpressionDefaults;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author SpicyRabbitLeg
 */
@SpringJUnitConfig(FactorIngestPermissionTest.Config.class)
class FactorIngestPermissionTest {

	@Autowired
	private FactorIngestController controller;

	@Autowired
	private FactorIngestService service;

	@Autowired
	private FactorSelectionController selections;

	@Autowired
	private FactorBacktestController backtests;

	@Autowired
	private FactorResearchService research;

	@Autowired
	private FactorScenarioCardController cards;

	@Autowired
	private FactorRuleSignalController signals;

	@Autowired
	private FactorIntradayQueryService intraday;

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void historicalMinuteArchivingUsesTheBackfillPermission() {
		var request = new com.mx.nqboard.factor.api.dto.ReplayMinuteBackfillDTO();
		authenticate("factor_ingest_view");
		assertThatThrownBy(() -> controller.replayMinutes(request)).isInstanceOf(AccessDeniedException.class);
		authenticate("factor_ingest_backfill");
		assertThat(controller.replayMinutes(request)).isNotNull();
	}

	@Test
	void readRoleCanListButOnlyBackfillRoleCanSubmit() {
		LocalDate day = LocalDate.of(2026, 12, 4);
		BackfillDTO request = new BackfillDTO(IngestDataset.DAILY, day, day, "fixture", "read-write");
		when(service.page(any(), any())).thenReturn(new Page<>());
		authenticate("factor_ingest_view");
		assertThat(controller.page(new Page<>(), new IngestQueryDTO()).getData()).isNotNull();
		assertThatThrownBy(() -> controller.backfill(request)).isInstanceOf(AccessDeniedException.class);

		authenticate("factor_ingest_backfill");
		when(service.backfill("854", request)).thenReturn(new RunIdVO("17"));
		assertThat(controller.backfill(request).getData().getRunId()).isEqualTo("17");
		verify(service).backfill("854", request);
	}

	@Test
	void selectionAndBacktestUseIndependentReadAndSubmitPermissions() {
		when(research.selections(any(), any())).thenReturn(new Page<>());
		when(research.backtests(any())).thenReturn(new Page<>());
		authenticate("factor_selection_view");
		assertThat(selections.page(new Page<>(), null).getData()).isNotNull();
		assertThatThrownBy(() -> backtests.page(new Page<>())).isInstanceOf(AccessDeniedException.class);

		DailyBacktestDTO request = new DailyBacktestDTO();
		authenticate("factor_backtest_view");
		assertThat(backtests.page(new Page<>()).getData()).isNotNull();
		assertThatThrownBy(() -> backtests.submit(request)).isInstanceOf(AccessDeniedException.class);

		authenticate("factor_backtest_run");
		when(research.submit(request, "854")).thenReturn(new RunIdVO("18"));
		assertThat(backtests.submit(request).getData().getRunId()).isEqualTo("18");
	}

	@Test
	void cardsAndSignalsRequireSeparateReadPermissions() {
		when(intraday.cards(any(), any())).thenReturn(new Page<>());
		when(intraday.signals(any(), any())).thenReturn(new Page<>());
		when(intraday.changes(0, 20)).thenReturn(new SignalChangesVO(List.of(), "0", false));
		authenticate("factor_card_view");
		assertThat(cards.page(new Page<>(), new ScenarioCardQueryDTO()).getData()).isNotNull();
		assertThatThrownBy(() -> signals.changes(0, 20)).isInstanceOf(AccessDeniedException.class);

		authenticate("factor_signal_view");
		assertThat(signals.page(new Page<>(), new IntradayQueryDTO()).getData()).isNotNull();
		assertThat(signals.changes(0, 20).getData().getItems()).isEmpty();
		assertThatThrownBy(() -> cards.card(1, null)).isInstanceOf(AccessDeniedException.class);
	}

	private void authenticate(String permission) {
		var authorities = List.of(new SimpleGrantedAuthority(permission));
		NqBoardUser user = new NqBoardUser(854L, 1L, "factor-test", "", "", true, true, true, true, authorities);
		SecurityContextHolder.getContext().setAuthentication(
				UsernamePasswordAuthenticationToken.authenticated(user, null, authorities));
	}

	@Configuration
	@EnableMethodSecurity
	@Import({FactorIngestController.class, FactorSelectionController.class, FactorBacktestController.class,
			FactorScenarioCardController.class, FactorRuleSignalController.class})
	static class Config {

		@Bean
		PermissionService pms() {
			return new PermissionService();
		}

		@Bean
		static AnnotationTemplateExpressionDefaults prePostTemplateDefaults() {
			return new AnnotationTemplateExpressionDefaults();
		}

		@Bean
		FactorIngestService service() {
			return mock(FactorIngestService.class);
		}

		@Bean
		com.mx.nqboard.factor.service.ReplayMinuteArchiveService replayMinutes() {
			return mock(com.mx.nqboard.factor.service.ReplayMinuteArchiveService.class);
		}

		@Bean
		FactorResearchService researchService() {
			return mock(FactorResearchService.class);
		}

		@Bean
		FactorIntradayQueryService intradayService() {
			return mock(FactorIntradayQueryService.class);
		}

	}

}
