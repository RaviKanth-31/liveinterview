package com.example.Livecode.service;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Minimal integration with Judge0:
 * 1) POST /submissions (no wait) -> returns token
 * 2) poll GET /submissions/{token} until status.completed true
 *
 * This implementation polls with WebClient and returns a CompletableFuture with final result map.
 */
@Service
public class Judge0Service {
    private static final Logger LOG = LoggerFactory.getLogger(Judge0Service.class);

    private final WebClient webClient;
    private final String baseUrl;
    private final String rapidHost;
    private final String rapidKey;
    private String judgeToken;

    public Judge0Service(
            @Value("${judge0.url}") String baseUrl,
            @Value("${judge0.rapidapi-host:}") String rapidHost,
            @Value("${judge0.rapidapi-key:}") String rapidKey
    ) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length()-1) : baseUrl;
        this.rapidHost = rapidHost;
        this.rapidKey = rapidKey;
        WebClient.Builder b = WebClient.builder().baseUrl(this.baseUrl);
        if (rapidHost != null && !rapidHost.isBlank()) {
            b.defaultHeader("X-RapidAPI-Host", rapidHost);
        }
        if (rapidKey != null && !rapidKey.isBlank()) {
            b.defaultHeader("X-RapidAPI-Key", rapidKey);
        }
        this.webClient = b.build();
    }

    public CompletableFuture<Map> submitAndPoll(String sourceCode, String stdin, int languageId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                // Use base64 encoding to be safe with binary outputs
                String srcB64 = Base64.getEncoder().encodeToString(sourceCode.getBytes());
                String stdinB64 = Base64.getEncoder().encodeToString((stdin == null ? "" : stdin).getBytes());

                Map<String, Object> submission = Map.of(
                        "source_code", srcB64,
                        "language_id", languageId,
                        "stdin", stdinB64,
                        "base64_encoded", true
                );

                // 1) POST submission (no wait=true) -> returns token
                Map resp = webClient.post()
                        .uri("/submissions")
                        .bodyValue(submission)
                        .retrieve()
                        .bodyToMono(Map.class)
                        .block(Duration.ofSeconds(10)); // quick submit

                if (resp == null || resp.get("token") == null) {
                    throw new RuntimeException("Judge0 submit returned no token");
                }
                String token = resp.get("token").toString();

                // 2 Poll for result
                int tries = 0;
                while (tries < 40) { // poll up to ~40 * 500ms = 20s
                    tries++;
                    Map status = webClient.get()
                            .uri(uriBuilder -> uriBuilder.path("/submissions/{token}")
                                    .queryParam("base64_encoded", "true")
                                    .queryParam("fields", "*")
                                    .build(token))
                            .retrieve()
                            .bodyToMono(Map.class)
                            .block(Duration.ofSeconds(10));

                    if (status == null) throw new RuntimeException("Judge0 returned null status");
                    Map st = (Map) status.get("status");
                    Object statusId = st != null ? st.get("id") : null;
                    // Judge0 status ids: 1 = In Queue, 2 = Processing, 3 = Accepted/complete (or status->description)
                    // But safest: check "status" object for "description" or check "status_id" fields
                    // Many Judge0 return "status" with "id" and "description"
                    boolean completed = status.get("status") != null && ((Map)status.get("status")).get("id") != null && ((Number)((Map)status.get("status")).get("id")).intValue() > 2;
                    // alt: check presence of stdout / stderr / compile_output
                    if (completed || status.get("stdout") != null || status.get("stderr") != null || status.get("compile_output") != null) {
                        // decode base64 fields
                        decodeBase64Fields(status);
                        return status;
                    }
                    Thread.sleep(500);
                }
                throw new RuntimeException("Timeout waiting for Judge0 result");
            } catch (Exception ex) {
                LOG.error("Judge0 error", ex);
                throw new RuntimeException(ex.getMessage(), ex);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private void decodeBase64Fields(Map status) {
        Base64.Decoder dec = Base64.getDecoder();
        for (String k : new String[]{"stdout", "stderr", "compile_output", "message", "token"}) {
            if (status.containsKey(k) && status.get(k) instanceof String) {
                String v = (String) status.get(k);
                try {
                    // many judge0 returns base64 for stdout/stderr when base64_encoded=true
                    String decoded = new String(dec.decode(v));
                    status.put(k, decoded);
                } catch (IllegalArgumentException ignored) { /* not base64 */ }
            }
        }
    }
}
