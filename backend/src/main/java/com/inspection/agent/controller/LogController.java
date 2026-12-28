package com.inspection.agent.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.agent.entity.InspectionReport;
import com.inspection.agent.entity.LlmInferLog;
import com.inspection.agent.entity.ToolExecuteLog;
import com.inspection.agent.service.HarnessAuditService;
import com.inspection.agent.service.InspectionReportService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/logs")
public class LogController {

    private final InspectionReportService reportService;
    private final HarnessAuditService auditService;
    private final ObjectMapper objectMapper;

    public LogController(
            InspectionReportService reportService,
            HarnessAuditService auditService,
            ObjectMapper objectMapper
    ) {
        this.reportService = reportService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/metrics")
    public Map<String, Object> getHarnessMetrics() {
        return auditService.getObservabilitySummary();
    }

    @GetMapping
    public List<Map<String, Object>> getAuditLogs() {
        List<Map<String, Object>> entries = new ArrayList<>();

        // 1. Real Harness tool execution logs (including QUERY_SKILL, LOCAL_FILE, LOG_ANALYZE, and BLOCKED security events)
        for (ToolExecuteLog t : auditService.listRecentToolLogs()) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("timestamp", t.getCreatedAt());
            String st = t.getStatus();
            line.put("level", "BLOCKED".equals(st) || "FAIL".equals(st) ? "ERROR"
                    : ("ATTENTION".equals(t.getResultLevel()) || "CRITICAL".equals(t.getResultLevel()) ? "WARN" : "OK"));
            line.put("source", "BLOCKED".equals(st) ? "SecurityGuard:" + t.getSkillKey() : "Tool:" + t.getSkillKey());
            line.put("command", t.getCommandText());
            line.put("durationMs", t.getDurationMs());
            line.put("message", String.format("[%s] %s — %s (%dms)",
                    st, t.getSkillName() != null ? t.getSkillName() : t.getSkillKey(),
                    t.getSummary() != null ? t.getSummary() : "", t.getDurationMs() != null ? t.getDurationMs() : 0));
            entries.add(line);
        }

        // 2. Real LLM inference logs (with prompt/completion token usage and latency)
        for (LlmInferLog l : auditService.listRecentLlmLogs()) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("timestamp", l.getCreatedAt());
            line.put("level", "SUCCESS".equals(l.getStatus()) ? "INFO" : "ERROR");
            line.put("source", "LLM:" + l.getStage());
            line.put("durationMs", l.getDurationMs());
            line.put("message", "SUCCESS".equals(l.getStatus())
                    ? String.format("模型 %s · tokens=%d (in %d / out %d) · 耗时 %dms",
                            l.getModelName(),
                            l.getTotalTokens() != null ? l.getTotalTokens() : 0,
                            l.getPromptTokens() != null ? l.getPromptTokens() : 0,
                            l.getCompletionTokens() != null ? l.getCompletionTokens() : 0,
                            l.getDurationMs() != null ? l.getDurationMs() : 0)
                    : String.format("模型 %s 推理失败：%s", l.getModelName(), l.getErrorMsg()));
            entries.add(line);
        }

        // 3. Historical inspection reports summary
        List<InspectionReport> reports = reportService.listRecent();
        for (InspectionReport r : reports) {
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("timestamp", r.getCreatedAt());
            header.put("level", "CRITICAL".equals(r.getHealthLevel()) ? "WARN" : "INFO");
            header.put("source", "Report:" + r.getTriggerType());
            header.put("reportId", r.getId());
            header.put("durationMs", r.getDurationMs());
            header.put("message", String.format("巡检报告 #%d「%s」· 引擎 %s · 健康分 %d/100 (%s) · 耗时 %dms",
                    r.getId(), r.getTitle(), r.getModelUsed(), r.getHealthScore(), r.getHealthLevel(),
                    r.getDurationMs() != null ? r.getDurationMs() : 0));
            entries.add(header);
        }

        entries.sort((a, b) -> {
            LocalDateTime ta = a.get("timestamp") instanceof LocalDateTime dt ? dt : LocalDateTime.MIN;
            LocalDateTime tb = b.get("timestamp") instanceof LocalDateTime dt ? dt : LocalDateTime.MIN;
            return tb.compareTo(ta);
        });

        return entries.size() > 200 ? entries.subList(0, 200) : entries;
    }
}
