package com.mx.nqboard.factor.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.common.mybatis.MybatisAutoConfiguration;
import com.mx.nqboard.factor.api.dto.BackfillDTO;
import com.mx.nqboard.factor.api.dto.IngestQueryDTO;
import com.mx.nqboard.factor.api.entity.IngestBatchEntity;
import com.mx.nqboard.factor.api.entity.IngestSliceEntity;
import com.mx.nqboard.factor.api.entity.SelectionTaskEntity;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.api.enums.IngestStatus;
import com.mx.nqboard.factor.config.FactorIngestProperties;
import com.mx.nqboard.factor.mapper.SelectionTaskMapper;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaQuery;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author SpicyRabbitLeg
 */
@SpringJUnitConfig(FactorIngestStoreTest.Config.class)
@EnabledIfEnvironmentVariable(named = "FACTOR_TEST_JDBC_URL", matches = ".+")
class FactorIngestStoreTest {

	@Autowired
	private FactorIngestStore store;

	@Autowired
	private SelectionTaskMapper tasks;

	@Autowired
	private Clock clock;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", () -> System.getenv("FACTOR_TEST_JDBC_URL"));
		registry.add("spring.datasource.username", () -> System.getenv("FACTOR_TEST_JDBC_USERNAME"));
		registry.add("spring.datasource.password", () -> System.getenv("FACTOR_TEST_JDBC_PASSWORD"));
	}

	@Test
	void persistsGapsAndReclaimsTheLeaseBeforePublishingOnce() {
		Instant now = Instant.parse("2026-10-23T13:00:00Z");
		when(clock.instant()).thenReturn(now);
		when(clock.withZone(com.mx.nqboard.factor.utils.FactorTime.SHANGHAI))
				.thenReturn(Clock.fixed(now, com.mx.nqboard.factor.utils.FactorTime.SHANGHAI));
		LocalDate date = LocalDate.of(2026, 10, 23);
		String requestId = UUID.randomUUID().toString();
		FactorIngestProperties properties = new FactorIngestProperties();
		FactorIngestServiceImpl service = new FactorIngestServiceImpl(store, properties, clock);
		BackfillDTO request = new BackfillDTO(IngestDataset.CLOSE, date, date, "fixed fixture", requestId);
		long id = Long.parseLong(service.backfill("test", request).getRunId());
		assertThat(service.backfill("test", request).getRunId()).isEqualTo(Long.toString(id));
		assertThatThrownBy(() -> service.backfill("test",
				new BackfillDTO(IngestDataset.DAILY, date, date, "changed", requestId)))
				.isInstanceOf(CheckedException.class);
		IngestBatchEntity first = store.claim();
		assertThat(first.getId()).isEqualTo(id);
		assertThat(store.claim()).isNull();

		ObjectMapper mapper = new ObjectMapper();
		FactorSourceCollector collector = new FactorSourceCollector(mock(TushareClient.class), properties, mapper, clock);
		FactorSourceCollector.Capture partial = collector.new Capture("TUSHARE");
		ObjectNode row = mapper.createObjectNode().put("close", 10);
		partial.expected = 3;
		partial.add("600000.SH", row, row, date.atTime(15, 0));
		partial.gaps.put("600001.SH", "EXPECTED_SECURITY_MISSING");
		partial.gaps.put("600002.SH", "EXPECTED_SECURITY_MISSING");
		IngestSliceEntity slice = store.save(first, date, IngestDataset.DAILY, partial);
		assertThat(store.records(slice.getId())).hasSize(1);
		assertThat(service.gaps(new Page<>(1, 10), id).getRecords()).hasSize(2);
		assertThat(service.page(new Page<>(1, 10), new IngestQueryDTO()).getRecords())
				.anyMatch(batch -> batch.getId().equals(Long.toString(id)));

		when(clock.instant()).thenReturn(now.plusSeconds(121));
		IngestBatchEntity recovered = store.claim();
		assertThat(recovered.getId()).isEqualTo(id);
		assertThat(recovered.getAttempt()).isEqualTo(first.getAttempt() + 1);
		assertThatThrownBy(() -> store.save(first, date, IngestDataset.DAILY, partial))
				.isInstanceOf(FactorIngestStore.StaleLease.class);
		FactorSourceCollector.Capture repaired = collector.new Capture("TUSHARE");
		repaired.expected = 1;
		repaired.add("600000.SH", row, row, date.atTime(15, 0));
		IngestSliceEntity ready = store.save(recovered, date, IngestDataset.DAILY, repaired);
		assertThat(service.gaps(new Page<>(1, 10), id).getTotal()).isZero();

		long snapshot = store.publish(recovered, date, date.plusDays(3), "{\"DAILY\":\"" + ready.getId() + "\"}",
				Map.of(IngestDataset.DAILY, ready.getId()));
		assertThat(store.publish(recovered, date, date.plusDays(3), "{}", Map.of())).isEqualTo(snapshot);
		assertThat(tasks.selectCount(lambdaQuery(SelectionTaskEntity.class).eq(SelectionTaskEntity::getSnapshotId, snapshot)))
				.isEqualTo(1);
		store.finish(recovered, IngestStatus.READY, snapshot, null, new FactorIngestStore.Totals(1, 1, 0, 0));
		assertThat(service.detail(id).getSnapshotId()).isEqualTo(Long.toString(snapshot));
	}

	@Test
	@EnabledIfEnvironmentVariable(named = "TUSHARE_TOKEN", matches = ".+")
	@EnabledIfEnvironmentVariable(named = "FACTOR_TEST_TRADE_DATE", matches = "\\d{4}-\\d{2}-\\d{2}")
	void capturesOneActualCloseIntoTheIsolatedDatabase() {
		LocalDate date = LocalDate.parse(System.getenv("FACTOR_TEST_TRADE_DATE"));
		Clock actual = Clock.systemUTC();
		when(clock.instant()).thenAnswer(invocation -> actual.instant());
		when(clock.withZone(com.mx.nqboard.factor.utils.FactorTime.SHANGHAI))
				.thenReturn(actual.withZone(com.mx.nqboard.factor.utils.FactorTime.SHANGHAI));
		FactorIngestProperties properties = new FactorIngestProperties();
		properties.setTushareToken(System.getenv("TUSHARE_TOKEN"));
		properties.setRequestsPerMinute(160);
		ObjectMapper mapper = new ObjectMapper();
		FactorSourceCollector collector = new FactorSourceCollector(new TushareClient(mapper, properties),
				properties, mapper, clock);
		FactorIngestServiceImpl service = new FactorIngestServiceImpl(store, properties, clock);
		long id = Long.parseLong(service.backfill("live-source-test",
				new BackfillDTO(IngestDataset.CLOSE, date, date, "live source verification", UUID.randomUUID().toString()))
				.getRunId());
		new FactorIngestWorker(store, collector, mapper, clock).poll();
		var result = service.detail(id);
		result.getSlices().forEach(slice -> LoggerFactory.getLogger(getClass())
				.info("{} {}: {}/{}, suspended {}, gaps {}, issue {}", slice.getDataset(), slice.getCoverage(),
						slice.getReceivedCount(), slice.getExpectedCount(), slice.getSuspendedCount(), slice.getGapCount(),
						slice.getError()));
		LoggerFactory.getLogger(getClass()).info("Live close {} run {}: {}, snapshot {}",
				date, id, result.getStatus(), result.getSnapshotId());
		assertThat(result.getSlices())
				.anyMatch(slice -> slice.getDataset() == IngestDataset.DAILY && slice.getReceivedCount() > 0);
		assertThat(result.getStatus()).isIn(IngestStatus.READY, IngestStatus.WAITING_DATA);
	}

	@Configuration
	@EnableTransactionManagement
	@MapperScan("com.mx.nqboard.factor.mapper")
	@Import({FactorIngestStore.class, MybatisAutoConfiguration.class})
	@ImportAutoConfiguration({DataSourceAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class,
			MybatisPlusAutoConfiguration.class})
	static class Config {

		@Bean
		Clock factorClock() {
			return mock(Clock.class);
		}

	}

}
