package com.mx.nqboard.factor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mx.nqboard.factor.config.FactorAgentProperties;
import lombok.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * @author SpicyRabbitLeg
 */
@Component
class FactorDifyClient {

	private static final int MAX_OUTPUT = 24000;
	private static final int MAX_ENVELOPE = 192000;

	private final FactorAgentProperties properties;
	private final FactorAgentContract contract;
	private final ObjectMapper mapper;
	private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
			.followRedirects(HttpClient.Redirect.NEVER).build();

	FactorDifyClient(FactorAgentProperties properties, FactorAgentContract contract, ObjectMapper mapper) {
		this.properties = properties;
		this.contract = contract;
		this.mapper = mapper;
	}

	Response run(String task, String payload, Duration remaining) {
		if (!StringUtils.hasText(properties.getApiKey())) {
			return Response.failure("DIFY_KEY_MISSING", false, null, null);
		}
		URI uri = endpoint(properties.getBaseUrl());
		if (uri == null) {
			return Response.failure("DIFY_ENDPOINT_INVALID", false, null, null);
		}
		long millis = Math.min(remaining.toMillis(), properties.getRequestTimeoutSeconds() * 1000L);
		if (millis <= 0) {
			return Response.failure("REVIEW_DEADLINE", false, null, null);
		}
		String body = mapper.valueToTree(Map.of("inputs", Map.of("task", task, "payload", payload),
				"response_mode", "blocking", "user", "nqboard-factor")).toString();
		HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofMillis(millis))
				.header("Authorization", "Bearer " + properties.getApiKey().strip()).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body)).build();
		CompletableFuture<HttpResponse<String>> exchange = client.sendAsync(request,
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		try {
			return decode(exchange.get(millis, TimeUnit.MILLISECONDS));
		}
		catch (TimeoutException ex) {
			exchange.cancel(true);
			return Response.failure("DIFY_TIMEOUT", true, null, null);
		}
		catch (InterruptedException ex) {
			exchange.cancel(true);
			Thread.currentThread().interrupt();
			return Response.failure("DIFY_INTERRUPTED", true, null, null);
		}
		catch (ExecutionException ex) {
			return Response.failure(ex.getCause() instanceof HttpTimeoutException ? "DIFY_TIMEOUT" : "DIFY_NETWORK",
					true, null, null);
		}
	}

	private Response decode(HttpResponse<String> response) {
		int status = response.statusCode();
		if (status == 401 || status == 403) {
			return Response.failure("DIFY_PERMISSION", false, null, null);
		}
		if (status == 429 || status >= 500) {
			return Response.failure(status == 429 ? "DIFY_RATE_LIMIT" : "DIFY_UNAVAILABLE", true, null, null);
		}
		if (status != 200 || response.body().length() > MAX_ENVELOPE) {
			return Response.failure(status == 200 ? "DIFY_RESPONSE_TOO_LARGE" : "DIFY_HTTP_" + status, false, null, null);
		}
		try {
			JsonNode envelope = contract.parse(response.body());
			JsonNode data = envelope.path("data");
			String runId = runId(envelope.path("workflow_run_id").asText(data.path("id").asText(null)));
			if (!"succeeded".equals(data.path("status").asText())) {
				return Response.failure("DIFY_WORKFLOW_FAILED", false, runId, null);
			}
			if (StringUtils.hasText(properties.getExpectedWorkflowId())
					&& !properties.getExpectedWorkflowId().equals(data.path("workflow_id").asText())) {
				return Response.failure("DIFY_WORKFLOW_MISMATCH", false, runId, null);
			}
			JsonNode output = data.path("outputs").path("result");
			if (!output.isTextual() || output.textValue().length() > MAX_OUTPUT) {
				return Response.failure("DIFY_OUTPUT_INVALID", false, runId, null);
			}
			return new Response(runId, output.textValue(), null, false);
		}
		catch (FactorAgentContract.Rejection ex) {
			return Response.failure(ex.getMessage(), false, null, null);
		}
	}

	private static URI endpoint(String baseUrl) {
		if (!StringUtils.hasText(baseUrl)) {
			return null;
		}
		try {
			URI base = URI.create(baseUrl.strip().replaceAll("/+$", ""));
			if (base.getHost() == null || base.getScheme() == null || !Set.of("http", "https").contains(base.getScheme())
					|| base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
					|| !base.getPath().endsWith("/v1")) {
				return null;
			}
			return URI.create(base + "/workflows/run");
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	private static String runId(String value) {
		return value != null && value.matches("[a-zA-Z0-9_-]{1,100}") ? value : null;
	}

	@Value
	static class Response {
		String runId;
		String output;
		String error;
		boolean retryable;

		private static Response failure(String error, boolean retryable, String runId, String output) {
			return new Response(runId, output, error, retryable);
		}
	}

}
