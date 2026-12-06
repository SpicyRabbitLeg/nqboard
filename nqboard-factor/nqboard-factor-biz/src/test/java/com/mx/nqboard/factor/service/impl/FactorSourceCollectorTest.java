package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.api.enums.IngestDataset;
import com.mx.nqboard.factor.config.FactorIngestProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author SpicyRabbitLeg
 */
class FactorSourceCollectorTest {

	private final ObjectMapper mapper = new ObjectMapper();
	private final LocalDate date = LocalDate.of(2026, 12, 4);
	private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T13:00:00Z"), ZoneOffset.UTC);

	@Test
	void validatesOhlcAndNormalizesProviderUnits() {
		ObjectNode row = bar();
		assertThat(FactorSourceCollector.validDaily(IngestDataset.DAILY, row)).isTrue();
		ObjectNode result = FactorSourceCollector.normalizeDaily(IngestDataset.DAILY, row);
		assertThat(result.path("volume_shares").decimalValue()).isEqualByComparingTo("12300");
		assertThat(result.path("amount_yuan").decimalValue()).isEqualByComparingTo("12500");
		assertThat(row.has("volume_shares")).isFalse();
		row.put("high", 4);
		assertThat(FactorSourceCollector.validDaily(IngestDataset.DAILY, row)).isFalse();
	}

	@Test
	void treatsTheVendorNoLimitSentinelAsValidWithoutInventingLimitPrices() {
		ObjectNode unlimited = mapper.createObjectNode().put("up_limit", new java.math.BigDecimal("99999.99"))
				.put("down_limit", 0);
		assertThat(FactorSourceCollector.validDaily(IngestDataset.STK_LIMIT, unlimited)).isTrue();
		ObjectNode normalized = FactorSourceCollector.normalizeDaily(IngestDataset.STK_LIMIT, unlimited);
		assertThat(normalized.path("price_limit_applies").asBoolean()).isFalse();
		assertThat(normalized.path("up_limit").isNull()).isTrue();
		assertThat(normalized.path("down_limit").isNull()).isTrue();
		assertThat(unlimited.path("up_limit").decimalValue()).isEqualByComparingTo("99999.99");

		unlimited.put("up_limit", 11);
		assertThat(FactorSourceCollector.validDaily(IngestDataset.STK_LIMIT, unlimited)).isFalse();
	}

	@Test
	void countsKnownSuspensionSeparatelyFromMissingStocks() {
		TushareClient client = mock(TushareClient.class);
		when(client.fetch(eq("daily"), eq(Map.of("trade_date", "20261204")), anyString(), any()))
				.thenReturn(List.of(bar(), bar()));
		FactorSourceCollector collector = new FactorSourceCollector(client, new FactorIngestProperties(), mapper, clock);
		ObjectNode security = mapper.createObjectNode();
		FactorSourceCollector.Capture result = collector.session(() -> {}).collect(IngestDataset.DAILY, date,
				Map.of("600000.SH", security, "600001.SH", security, "600002.SH", security), Set.of("600001.SH"));
		assertThat(result.expected).isEqualTo(3);
		assertThat(result.suspended).isOne();
		assertThat(result.rows).containsOnlyKeys("600000.SH");
		assertThat(result.gaps).containsExactlyEntriesOf(Map.of("600002.SH", "EXPECTED_SECURITY_MISSING"));
		assertThat(result.complete()).isFalse();
	}

	@Test
	void distinguishesDeniedAccessFromAnEmptyDataset() {
		TushareClient client = mock(TushareClient.class);
		when(client.fetch(eq("anns_d"), any(), anyString(), any()))
				.thenThrow(new TushareClient.SourceFailure("PERMISSION_DENIED"));
		FactorSourceCollector collector = new FactorSourceCollector(client, new FactorIngestProperties(), mapper, clock);
		FactorSourceCollector.Capture result = collector.session(() -> {}).collect(IngestDataset.NEWS, date, Map.of(), Set.of());
		assertThat(result.complete()).isFalse();
		assertThat(result.gaps).containsExactlyEntriesOf(Map.of("DATASET", "PERMISSION_DENIED"));
	}

	@Test
	void resolvesNextOpenDayAndStopsAtCalendarGaps() {
		LocalDate friday = date;
		LocalDate tuesday = date.plusDays(4);
		Map<String, ObjectNode> calendars = new java.util.HashMap<>();
		for (String exchange : List.of("SSE", "SZSE")) {
			for (int offset = 0; offset <= 4; offset++) {
				calendars.put(exchange + ":" + friday.plusDays(offset), mapper.createObjectNode()
						.put("is_open", offset == 0 || offset == 4 ? 1 : 0));
			}
		}
		assertThat(FactorIngestWorker.nextTradingDay(friday, calendars)).isEqualTo(tuesday);
		calendars.remove("SZSE:" + date.plusDays(3));
		assertThat(FactorIngestWorker.nextTradingDay(friday, calendars)).isNull();
	}

	private ObjectNode bar() {
		return mapper.createObjectNode().put("ts_code", "600000.SH").put("trade_date", "20261204")
				.put("open", 10).put("high", 12).put("low", 9).put("close", 11).put("pre_close", 10)
				.put("vol", 123).put("amount", 12.5);
	}

}
