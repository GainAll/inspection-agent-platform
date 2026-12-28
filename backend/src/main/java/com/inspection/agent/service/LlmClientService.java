package com.inspection.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.agent.entity.LlmModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.Proxy;
import java.time.Duration;
import java.util.*;

@Service
public class LlmClientService {

    public record LlmCallResult(
            String content,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            long durationMs,
            String modelName
    ) {}

    private final ObjectMapper objectMapper;
    private final HarnessAuditService auditService;

    @Autowired
    public LlmClientService(ObjectMapper objectMapper, HarnessAuditService auditService) {
        this.objectMapper = objectMapper;
        this.auditService = auditService;
    }

    public LlmClientService(ObjectMapper objectMapper) {
        this(objectMapper, null);
    }

    public boolean isRealLlmUsable(LlmModel model) {
        if (model == null || "BUILTIN_RULE".equalsIgnoreCase(model.getProvider())) {
            return false;
        }
        if (model.getBaseUrl() == null || model.getBaseUrl().isBlank()) {
            return false;
        }
        if ("OLLAMA".equalsIgnoreCase(model.getProvider())) {
            return true;
        }
        return model.getApiKey() != null && !model.getApiKey().isBlank();
    }

    public String chatCompletion(LlmModel model, String systemPrompt, String userPrompt) {
        return chatCompletionAudited(model, systemPrompt, userPrompt, null, null, "CHAT").content();
    }

    public LlmCallResult chatCompletionAudited(
            LlmModel model,
            String systemPrompt,
            String userPrompt,
            String requestId,
            String sessionId,
            String stage
    ) {
        return chatMessagesAudited(model, List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        ), requestId, sessionId, stage);
    }

    public String chatMessages(LlmModel model, List<Map<String, String>> messages) {
        return chatMessagesAudited(model, messages, null, null, "CHAT").content();
    }

    public LlmCallResult chatMessagesAudited(
            LlmModel model,
            List<Map<String, String>> messages,
            String requestId,
            String sessionId,
            String stage
    ) {
        if (!isRealLlmUsable(model)) {
            throw new IllegalStateException("当前模型未配置可用接口或属于内置规则引擎");
        }
        String endpoint = normalizeEndpoint(model.getBaseUrl());
        int timeoutSec = model.getTimeoutSeconds() != null && model.getTimeoutSeconds() > 0 ? model.getTimeoutSeconds() : 60;
        int promptChars = messages.stream()
                .mapToInt(m -> m.get("content") != null ? m.get("content").length() : 0)
                .sum();

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(Math.min(8, timeoutSec)).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(timeoutSec).toMillis());
        if (endpoint.contains("127.0.0.1") || endpoint.contains("localhost")) {
            factory.setProxy(Proxy.NO_PROXY);
        }

        RestClient client = RestClient.builder()
                .requestFactory(factory)
                .build();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model.getModelName());
        body.put("temperature", model.getTemperature() != null ? model.getTemperature() : 0.2);
        body.put("max_tokens", model.getMaxTokens() != null ? model.getMaxTokens() : 2048);
        body.put("messages", messages);

        if ("OLLAMA".equalsIgnoreCase(model.getProvider()) && model.getModelName() != null
                && model.getModelName().toLowerCase(Locale.ROOT).contains("qwen3")) {
            body.put("think", false);
        }

        long start = System.currentTimeMillis();
        Exception lastErr = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                RestClient.RequestBodySpec req = client.post()
                        .uri(endpoint)
                        .contentType(MediaType.APPLICATION_JSON);
                if (model.getApiKey() != null && !model.getApiKey().isBlank()) {
                    req.header("Authorization", "Bearer " + model.getApiKey().trim());
                }

                String responseStr = req.body(body).retrieve().body(String.class);
                long durationMs = System.currentTimeMillis() - start;

                JsonNode root = objectMapper.readTree(responseStr);
                JsonNode content = root.path("choices").path(0).path("message").path("content");
                if (content.isMissingNode() || content.isNull()) {
                    throw new RuntimeException("模型返回内容为空");
                }
                String text = content.asText().replaceAll("(?s)<think>.*?</think>\\s*", "");
                int closeThinkIdx = text.indexOf("</think>");
                if (closeThinkIdx >= 0) {
                    text = text.substring(closeThinkIdx + "</think>".length());
                }
                text = text.trim();

                JsonNode usage = root.path("usage");
                int pTok = usage.path("prompt_tokens").asInt(Math.max(1, promptChars / 2));
                int cTok = usage.path("completion_tokens").asInt(Math.max(1, text.length() / 2));
                int tTok = usage.path("total_tokens").asInt(pTok + cTok);

                if (auditService != null) {
                    auditService.recordLlmInfer(
                            requestId, sessionId, stage, model,
                            promptChars, text.length(), pTok, cTok, tTok,
                            durationMs, "SUCCESS", null
                    );
                }
                return new LlmCallResult(text, pTok, cTok, tTok, durationMs, model.getModelName());
            } catch (Exception e) {
                lastErr = e;
                if (attempt < 2) {
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        long durationMs = System.currentTimeMillis() - start;
        String errMsg = lastErr != null ? lastErr.getMessage() : "未知推理异常";
        if (auditService != null) {
            auditService.recordLlmInfer(
                    requestId, sessionId, stage, model,
                    promptChars, 0, 0, 0, 0,
                    durationMs, "FAIL", errMsg
            );
        }
        throw new RuntimeException("调用大模型失败: " + errMsg, lastErr);
    }

    public List<Map<String, Object>> discoverOllamaModels(String ollamaBase) {
        String host = (ollamaBase != null && !ollamaBase.isBlank()) ? ollamaBase.trim() : "http://127.0.0.1:11434";
        if (host.endsWith("/v1")) host = host.substring(0, host.length() - 3);
        if (host.endsWith("/")) host = host.substring(0, host.length() - 1);

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        factory.setProxy(Proxy.NO_PROXY);
        RestClient client = RestClient.builder().requestFactory(factory).build();

        String resp = client.get().uri(host + "/api/tags").retrieve().body(String.class);
        List<Map<String, Object>> models = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(resp);
            JsonNode arr = root.path("models");
            if (arr.isArray()) {
                for (JsonNode n : arr) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", n.path("name").asText());
                    long sizeBytes = n.path("size").asLong(0);
                    item.put("sizeGb", Math.round((sizeBytes / 1024.0 / 1024.0 / 1024.0) * 10.0) / 10.0);
                    item.put("parameterSize", n.path("details").path("parameter_size").asText(""));
                    item.put("family", n.path("details").path("family").asText(""));
                    models.add(item);
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("解析 Ollama 模型列表失败: " + e.getMessage(), e);
        }
        return models;
    }

    public Map<String, Object> testConnection(LlmModel model) {
        long start = System.currentTimeMillis();
        Map<String, Object> res = new LinkedHashMap<>();
        if ("BUILTIN_RULE".equalsIgnoreCase(model.getProvider())) {
            res.put("ok", true);
            res.put("latencyMs", System.currentTimeMillis() - start);
            res.put("message", "内置兜底引擎已就绪（免 Key）");
            return res;
        }
        if (!isRealLlmUsable(model)) {
            res.put("ok", false);
            res.put("latencyMs", System.currentTimeMillis() - start);
            res.put("message", "请先填写接口地址与 API Key");
            return res;
        }
        try {
            LlmCallResult call = chatCompletionAudited(
                    model,
                    "你是连通性测试助手。",
                    "只回复：OK",
                    "healthcheck-" + System.currentTimeMillis(),
                    "system",
                    "TEST"
            );
            String reply = call.content();
            res.put("ok", true);
            res.put("latencyMs", call.durationMs());
            res.put("tokens", call.totalTokens());
            res.put("message", "连接正常：" + (reply.length() > 60 ? reply.substring(0, 60) : reply));
        } catch (Exception e) {
            res.put("ok", false);
            res.put("latencyMs", System.currentTimeMillis() - start);
            res.put("message", "连接失败：" + e.getMessage());
        }
        return res;
    }

    private String normalizeEndpoint(String baseUrl) {
        String trimmed = baseUrl.trim();
        if (trimmed.endsWith("/chat/completions")) {
            return trimmed;
        }
        if (trimmed.endsWith("/")) {
            return trimmed + "chat/completions";
        }
        return trimmed + "/chat/completions";
    }
}
