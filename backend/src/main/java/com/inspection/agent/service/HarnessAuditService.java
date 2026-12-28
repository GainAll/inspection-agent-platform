package com.inspection.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.agent.dto.SkillExecutionResult;
import com.inspection.agent.entity.LlmInferLog;
import com.inspection.agent.entity.LlmModel;
import com.inspection.agent.entity.SkillDefinition;
import com.inspection.agent.entity.ToolExecuteLog;
import com.inspection.agent.repository.LlmInferLogRepository;
import com.inspection.agent.repository.ToolExecuteLogRepository;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Harness Observability & Audit Persistence Service.
 * Persists every LLM inference (with token usage & latency) and every Skill execution
 * (including security blocks and errors) to MySQL for full-trace auditing.
 */
@Service
public class HarnessAuditService {

    private final LlmInferLogRepository llmLogRepository;
    private final ToolExecuteLogRepository toolLogRepository;
    private final ObjectMapper objectMapper;

    public HarnessAuditService(
            LlmInferLogRepository llmLogRepository,
            ToolExecuteLogRepository toolLogRepository,
            ObjectMapper objectMapper
    ) {
        this.llmLogRepository = llmLogRepository;
        this.toolLogRepository = toolLogRepository;
        this.objectMapper = objectMapper;
    }

    public void recordLlmInfer(
            String requestId,
            String sessionId,
            String stage,
            LlmModel model,
            int promptChars,
            int responseChars,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            long durationMs,
            String status,
            String errorMsg
    ) {
        if (llmLogRepository == null) return;
        try {
            LlmInferLog log = new LlmInferLog();
            log.setRequestId(requestId != null ? requestId : "req-" + System.currentTimeMillis());
            log.setSessionId(sessionId);
            log.setStage(stage != null ? stage : "CHAT");
            log.setModelName(model != null && model.getModelName() != null ? model.getModelName() : "unknown");
            log.setProvider(model != null ? model.getProvider() : "UNKNOWN");
            log.setPromptChars(promptChars);
            log.setResponseChars(responseChars);
            log.setPromptTokens(promptTokens);
            log.setCompletionTokens(completionTokens);
            log.setTotalTokens(totalTokens);
            log.setDurationMs(durationMs);
            log.setStatus(status);
            log.setErrorMsg(truncate(errorMsg, 480));
            llmLogRepository.save(log);
        } catch (Exception ignored) {
        }
    }

    public void recordToolExecution(
            String requestId,
            String sessionId,
            SkillDefinition skill,
            String commandText,
            Map<String, Object> runtimeArgs,
            SkillExecutionResult result
    ) {
        if (toolLogRepository == null) return;
        try {
            ToolExecuteLog log = new ToolExecuteLog();
            log.setRequestId(requestId != null ? requestId : "req-" + System.currentTimeMillis());
            log.setSessionId(sessionId);
            log.setSkillKey(skill != null ? skill.getSkillKey() : "unknown");
            log.setSkillName(skill != null ? skill.getName() : "未知技能");
            log.setExecutionType(skill != null ? skill.getExecutionType() : "UNKNOWN");
            log.setCommandText(truncate(commandText, 290));
            log.setParamsJson(truncate(toJson(runtimeArgs != null ? runtimeArgs : Map.of()), 1500));

            String errMsg = result != null ? result.getErrorMessage() : null;
            boolean blocked = errMsg != null && (errMsg.contains("安全拦截") || errMsg.contains("白名单"));
            String st = (result != null && result.isSuccess()) ? "SUCCESS" : (blocked ? "BLOCKED" : "FAIL");
            log.setStatus(st);
            log.setResultLevel(result != null ? result.getLevel() : "ERROR");
            log.setSummary(truncate(result != null ? result.getPlainSummary() : "无结果", 480));
            log.setDurationMs(result != null ? result.getDurationMs() : 0L);
            toolLogRepository.save(log);
        } catch (Exception ignored) {
        }
    }

    public Map<String, Object> getObservabilitySummary() {
        List<LlmInferLog> llmLogs = llmLogRepository.findTop100ByOrderByCreatedAtDesc();
        List<ToolExecuteLog> toolLogs = toolLogRepository.findTop100ByOrderByCreatedAtDesc();

        long totalTokens = llmLogs.stream().mapToLong(l -> l.getTotalTokens() != null ? l.getTotalTokens() : 0).sum();
        long promptTokens = llmLogs.stream().mapToLong(l -> l.getPromptTokens() != null ? l.getPromptTokens() : 0).sum();
        long completionTokens = llmLogs.stream().mapToLong(l -> l.getCompletionTokens() != null ? l.getCompletionTokens() : 0).sum();
        double avgLlmMs = llmLogs.stream()
                .filter(l -> "SUCCESS".equals(l.getStatus()) && l.getDurationMs() != null)
                .mapToLong(LlmInferLog::getDurationMs)
                .average()
                .orElse(0.0);

        long totalTools = toolLogs.size();
        long successTools = toolLogs.stream().filter(t -> "SUCCESS".equals(t.getStatus())).count();
        long blockedTools = toolLogs.stream().filter(t -> "BLOCKED".equals(t.getStatus())).count();
        long failedTools = toolLogs.stream().filter(t -> "FAIL".equals(t.getStatus())).count();
        double avgToolMs = toolLogs.stream()
                .filter(t -> t.getDurationMs() != null)
                .mapToLong(ToolExecuteLog::getDurationMs)
                .average()
                .orElse(0.0);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("recentLlmCalls", llmLogs.size());
        summary.put("totalTokens", totalTokens);
        summary.put("promptTokens", promptTokens);
        summary.put("completionTokens", completionTokens);
        summary.put("avgLlmLatencyMs", Math.round(avgLlmMs));
        summary.put("recentToolCalls", totalTools);
        summary.put("toolSuccessCount", successTools);
        summary.put("securityBlockedCount", blockedTools);
        summary.put("toolFailCount", failedTools);
        summary.put("toolSuccessRate", totalTools == 0 ? 100.0 : Math.round((successTools * 1000.0) / totalTools) / 10.0);
        summary.put("avgToolLatencyMs", Math.round(avgToolMs));
        return summary;
    }

    public List<LlmInferLog> listRecentLlmLogs() {
        return llmLogRepository.findTop100ByOrderByCreatedAtDesc();
    }

    public List<ToolExecuteLog> listRecentToolLogs() {
        return toolLogRepository.findTop100ByOrderByCreatedAtDesc();
    }

    private String toJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }
}
