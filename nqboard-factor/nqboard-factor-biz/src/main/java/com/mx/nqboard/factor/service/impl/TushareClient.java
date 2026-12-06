package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mx.nqboard.factor.config.FactorIngestProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * @author SpicyRabbitLeg
 */
@Component
public class TushareClient {

	private static final int PAGE_SIZE = 1000;
	private static final int MAX_PAGES = 100;
	private final ObjectMapper objectMapper;
	private final FactorIngestProperties properties;
	private final HttpClient http;
	private long lastRequestNanos;

	public TushareClient(ObjectMapper objectMapper, FactorIngestProperties properties) {
		this.objectMapper = objectMapper;
		this.properties = properties;
		this.http = HttpClient.newBuilder().connectTimeout(properties.requestTimeout()).build();
	}

	List<ObjectNode> fetch(String api, Map<String, String> params, String fields, Runnable heartbeat) {
		List<ObjectNode> records = new ArrayList<>();
		Set<List<ObjectNode>> seenPages = new HashSet<>();
		for (int page = 0; page < MAX_PAGES; page++) {
			Map<String, Object> query = new HashMap<>(params);
			query.put("limit", PAGE_SIZE);
			query.put("offset", page * PAGE_SIZE);
			List<ObjectNode> rows = fetchPage(api, query, fields, heartbeat);
			if (rows.size() > PAGE_SIZE || !rows.isEmpty() && !seenPages.add(rows)) {
				throw new SourceFailure("PAGE_LIMIT_OR_REPEATED_PAGE");
			}
			records.addAll(rows);
			if (rows.size() < PAGE_SIZE) {
				return records;
			}
		}
		throw new SourceFailure("PAGE_LIMIT_OR_REPEATED_PAGE");
	}

	private List<ObjectNode> fetchPage(String api, Map<String, Object> params, String fields, Runnable heartbeat) {
		if (properties.getTushareToken() == null || properties.getTushareToken().isBlank()) {
			throw new SourceFailure("TOKEN_UNCONFIGURED");
		}
		if (!"https".equalsIgnoreCase(properties.getTushareUrl().getScheme())) {
			throw new SourceFailure("HTTPS_REQUIRED");
		}

		for (int attempt = 0; attempt < 3; attempt++) {
			heartbeat.run();
			try {
				throttle();
				HttpRequest request = HttpRequest.newBuilder(properties.getTushareUrl())
						.timeout(properties.requestTimeout())
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(Map.of(
								"api_name", api, "token", properties.getTushareToken(), "params", params, "fields", fields))))
						.build();
				HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
				if (response.statusCode() == 429 || response.statusCode() >= 500) {
					throw new IOException("Transient Tushare HTTP response");
				}
				if (response.statusCode() != 200) {
					throw new SourceFailure("HTTP_" + response.statusCode());
				}
				JsonNode envelope = objectMapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
						.readTree(response.body());
				int code = envelope.path("code").asInt(-1);
				if (code == 2002 || code == 40203) {
					throw new SourceFailure("PERMISSION_DENIED");
				}
				if (code != 0) {
					String message = envelope.path("msg").asText();
					if (message.contains("频次") || message.contains("频率") || message.contains("限流")) {
						throw new IOException("Tushare request limit");
					}
					if (message.contains("权限") || message.contains("积分")) {
						throw new SourceFailure("PERMISSION_DENIED");
					}
					throw new SourceFailure("PROVIDER_" + code);
				}
				return decode(envelope.path("data"));
			}
			catch (IOException ex) {
				if (attempt == 2) {
					throw new SourceFailure("SOURCE_UNAVAILABLE");
				}
				park(1000L << attempt);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new SourceFailure("INTERRUPTED");
			}
		}
		throw new SourceFailure("SOURCE_UNAVAILABLE");
	}

	private List<ObjectNode> decode(JsonNode data) {
		JsonNode columns = data.path("fields");
		JsonNode items = data.path("items");
		if (!columns.isArray() || !items.isArray()) {
			throw new SourceFailure("INVALID_RESPONSE");
		}
		List<ObjectNode> rows = new ArrayList<>(items.size());
		for (JsonNode item : items) {
			if (!item.isArray() || columns.size() != item.size()) {
				throw new SourceFailure("INVALID_RESPONSE");
			}
			ObjectNode row = objectMapper.createObjectNode();
			for (int index = 0; index < columns.size(); index++) {
				row.set(columns.get(index).asText(), item.get(index));
			}
			rows.add(row);
		}
		return rows;
	}

	private synchronized void throttle() throws InterruptedException {
		long interval = TimeUnit.MINUTES.toNanos(1) / properties.getRequestsPerMinute();
		if (lastRequestNanos != 0L) {
			long remaining = interval - (System.nanoTime() - lastRequestNanos);
			if (remaining > 0) {
				TimeUnit.NANOSECONDS.sleep(remaining);
			}
		}
		lastRequestNanos = System.nanoTime();
	}

	private void park(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new SourceFailure("INTERRUPTED");
		}
	}

	static class SourceFailure extends RuntimeException {

		SourceFailure(String reason) {
			super(reason);
		}

	}

}
