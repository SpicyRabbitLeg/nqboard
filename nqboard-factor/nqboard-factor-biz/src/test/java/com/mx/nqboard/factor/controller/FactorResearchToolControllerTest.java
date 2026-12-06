package com.mx.nqboard.factor.controller;

import com.mx.nqboard.factor.api.vo.ResearchQueryVO;
import com.mx.nqboard.factor.config.FactorResearchToolProperties;
import com.mx.nqboard.factor.service.FactorResearchToolService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FactorResearchToolControllerTest {

	private static final String TEST_KEY = "fixture-secret-only-for-controller-tests";
	private final FactorResearchToolService service = mock(FactorResearchToolService.class);
	private final FactorResearchToolProperties properties = new FactorResearchToolProperties();
	private MockMvc mvc;

	@BeforeEach
	void setup() {
		properties.setEnabled(true);
		properties.setKey(TEST_KEY);
		mvc = MockMvcBuilders.standaloneSetup(new FactorResearchToolController(properties, service)).build();
	}

	@Test
	void rejectsRequestsWithoutTheScopedKey() throws Exception {
		mvc.perform(get("/research-tools/daily").param("symbol", "600000.SH")).andExpect(status().isUnauthorized());
		mvc.perform(get("/research-tools/daily").param("symbol", "600000.SH")
				.header("X-Factor-Research-Key", "incorrect")).andExpect(status().isUnauthorized());
		properties.setEnabled(false);
		mvc.perform(get("/research-tools/daily").param("symbol", "600000.SH")
				.header("X-Factor-Research-Key", TEST_KEY)).andExpect(status().isNotFound());
		verifyNoInteractions(service);
	}

	@Test
	void bindsDefaultsAndRejectsOutOfScopeInput() throws Exception {
		when(service.daily(any())).thenReturn(new ResearchQueryVO("NO_DATA", "daily",
				"2026-12-04T10:00:00+08:00", List.of(), false, "DAILY_NOT_CLOSED"));
		mvc.perform(get("/research-tools/daily").param("symbol", "600000.SH")
				.header("X-Factor-Research-Key", TEST_KEY))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.reason").value("DAILY_NOT_CLOSED"))
				.andExpect(jsonPath("$.data.queriedAt").value("2026-12-04T10:00:00+08:00"));
		mvc.perform(get("/research-tools/minutes").param("symbol", "600000.SH").param("limit", "121")
				.header("X-Factor-Research-Key", TEST_KEY)).andExpect(status().isBadRequest());
		mvc.perform(get("/research-tools/daily").param("symbol", "*")
				.header("X-Factor-Research-Key", TEST_KEY)).andExpect(status().isBadRequest());
		mvc.perform(post("/research-tools/daily").header("X-Factor-Research-Key", TEST_KEY))
				.andExpect(status().isMethodNotAllowed());
	}

}
