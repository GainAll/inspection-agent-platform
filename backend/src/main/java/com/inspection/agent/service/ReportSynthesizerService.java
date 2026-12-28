package com.inspection.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.agent.dto.AgentStepEvent;
import com.inspection.agent.dto.ReportFindingDto;
import com.inspection.agent.dto.ReportRecommendationDto;
import com.inspection.agent.dto.SkillExecutionResult;
import com.inspection.agent.entity.InspectionReport;
import com.inspection.agent.entity.LlmModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Synthesizes standardized Server Metrics (【服务器指标】) inspection reports
 * with binary Pass/Fail status and ultra-concise UX-writing copy.
 */
@Service
public class ReportSynthesizerService {

    private final LlmClientService llmClientService;
    private final SopKnowledgeBaseService sopKnowledgeBaseService;
    private final ObjectMapper objectMapper;

    @Autowired
    public ReportSynthesizerService(
            LlmClientService llmClientService,
            SopKnowledgeBaseService sopKnowledgeBaseService,
            ObjectMapper objectMapper
    ) {
        this.llmClientService = llmClientService;
        this.sopKnowledgeBaseService = sopKnowledgeBaseService;
        this.objectMapper = objectMapper;
    }

    public ReportSynthesizerService(LlmClientService llmClientService, ObjectMapper objectMapper) {
        this(llmClientService, null, objectMapper);
    }

    public InspectionReport synthesize(
            String userPrompt,
            String triggerType,
            LlmModel model,
            List<SkillExecutionResult> skillResults,
            List<AgentStepEvent> steps,
            long totalDurationMs
    ) {
        List<ReportFindingDto> findings = new ArrayList<>();
        String hostName = "localhost";
        String osInfo = System.getProperty("os.name") + " " + System.getProperty("os.version");
        Map<String, Object> rawMetrics = new LinkedHashMap<>();
        List<ReportRecommendationDto> recommendations = new ArrayList<>();
        Map<String, Object> processRaw = null;

        for (SkillExecutionResult r : skillResults) {
            Map<String, Object> raw = r.getRawData();
            rawMetrics.put(r.getSkillKey(), raw != null ? raw : Map.of("error", String.valueOf(r.getErrorMessage())));

            if ("host_system_overview".equals(r.getSkillKey()) && raw != null) {
                hostName = String.valueOf(raw.getOrDefault("hostName", hostName));
                osInfo = String.valueOf(raw.getOrDefault("osInfo", osInfo));
            }
            if ("host_process_top".equals(r.getSkillKey()) && raw != null) {
                processRaw = raw;
            }
            expandToServerMetrics(r, findings);
        }

        findings.sort(Comparator.comparingInt(ReportFindingDto::getPriority));

        long failCount = findings.stream().filter(f -> !"HEALTHY".equals(f.getLevel())).count();
        int score = findings.isEmpty() ? 100 : (int) Math.max(20, Math.round((findings.size() - failCount) * 100.0 / findings.size()));
        String healthLevel = failCount == 0 ? "HEALTHY" : (failCount >= 2 || findings.stream().anyMatch(f -> "CRITICAL".equals(f.getLevel())) ? "CRITICAL" : "ATTENTION");

        buildConciseRecommendations(skillResults, processRaw, recommendations);
        enrichRecommendationsWithSopRag(findings, recommendations);

        // Deterministic base TL;DR + optional grounded LLM enhancement when anomalies exist
        String tldr = buildConciseTldr(findings, failCount);
        if (failCount > 0 && llmClientService != null && llmClientService.isRealLlmUsable(model)) {
            try {
                String enhanced = enhanceSummaryWithLlm(model, userPrompt, findings);
                if (enhanced != null && enhanced.length() >= 10 && enhanced.length() <= 140) {
                    tldr = enhanced;
                }
            } catch (Exception ignored) {
                // Keep deterministic TL;DR on LLM failure
            }
        }
        String modelLabel = model != null ? model.getName().replaceAll("（.*?）", "").trim() : "内置巡检引擎";

        String nowStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        String title = buildReportTitle(userPrompt, nowStr);
        String markdown = buildMarkdown(title, hostName, osInfo, nowStr, findings, tldr, recommendations, modelLabel);

        InspectionReport report = new InspectionReport();
        report.setTitle(title);
        report.setHostName(hostName);
        report.setOsInfo(osInfo);
        report.setTriggerType(triggerType != null ? triggerType : "AGENT_CHAT");
        report.setModelUsed(modelLabel);
        report.setHealthScore(score);
        report.setHealthLevel(healthLevel);
        report.setTldrSummary(tldr);
        report.setFindingsJson(toJson(findings));
        report.setRecommendationsJson(toJson(recommendations));
        report.setRawMetricsJson(toJson(rawMetrics));
        report.setExecutionStepsJson(toJson(steps));
        report.setMarkdownContent(markdown);
        report.setDurationMs(totalDurationMs);
        return report;
    }

    private void expandToServerMetrics(SkillExecutionResult r, List<ReportFindingDto> findings) {
        Map<String, Object> raw = r.getRawData();
        if (!r.isSuccess() || raw == null) {
            findings.add(makeFinding(r.getSkillKey(), r.getSkillName(), "ERROR", "采集失败", null,
                    r.getErrorMessage() != null ? r.getErrorMessage() : "执行出错", r.getThresholdHint()));
            return;
        }

        switch (r.getSkillKey()) {
            case "host_cpu_inspect" -> {
                double usage = toDouble(raw.get("cpuUsagePercent"), 0);
                int cores = toInt(raw.get("logicalCores"), 1);
                double l1 = toDouble(raw.get("loadAvg1m"), 0);
                double l5 = toDouble(raw.get("loadAvg5m"), 0);
                double l15 = toDouble(raw.get("loadAvg15m"), 0);
                findings.add(makeFinding("host_cpu_inspect", "CPU 利用率", r.getLevel(), usage + "%", usage,
                        cores + " 核 · " + r.getThresholdHint(), r.getThresholdHint()));
                String loadLevel = l1 > cores * 1.2 ? "ATTENTION" : "HEALTHY";
                findings.add(makeFinding("host_cpu_load", "CPU 负载（1/5/15min）", loadLevel,
                        String.format("%.2f / %.2f / %.2f", l1, l5, l15), null,
                        "逻辑核数 " + cores + " · 正常 ≤ " + String.format("%.0f", cores * 1.2), "≤ " + String.format("%.0f", cores * 1.2)));
            }
            case "host_memory_inspect" -> {
                double usage = toDouble(raw.get("usagePercent"), 0);
                double usedGb = toDouble(raw.get("usedGb"), 0);
                double totalGb = toDouble(raw.get("totalGb"), 0);
                double swapUsed = toDouble(raw.get("swapUsedGb"), 0);
                double swapTotal = toDouble(raw.get("swapTotalGb"), 0);
                double swapPct = toDouble(raw.get("swapUsagePercent"), 0);
                findings.add(makeFinding("host_memory_inspect", "内存利用率", r.getLevel(),
                        String.format("%.1f%%", usage), usage,
                        String.format("已用 %.1f / %.1f GB · %s", usedGb, totalGb, r.getThresholdHint()), r.getThresholdHint()));
                String swapLevel = swapPct >= 85 ? "ATTENTION" : "HEALTHY";
                findings.add(makeFinding("host_swap_inspect", "Swap 交换空间", swapLevel,
                        String.format("%.1f%%", swapPct), swapPct,
                        String.format("已用 %.1f / %.1f GB · 阈值 ≤85%%", swapUsed, swapTotal), "阈值 ≤85%"));
            }
            case "host_disk_inspect" -> {
                double usage = toDouble(raw.get("usagePercent"), 0);
                double freeGb = toDouble(raw.get("freeGb"), 0);
                double totalGb = toDouble(raw.get("totalGb"), 0);
                findings.add(makeFinding("host_disk_inspect", "主磁盘使用率", r.getLevel(),
                        String.format("%.1f%%", usage), usage,
                        String.format("剩余 %.1f / %.1f GB · %s", freeGb, totalGb, r.getThresholdHint()), r.getThresholdHint()));
            }
            case "host_process_top" -> {
                String topMem = extractTopProcess(raw, "topByMemory", "memoryMb", "MB");
                findings.add(makeFinding("host_process_top", "活跃进程与高占用", "HEALTHY",
                        raw.get("totalProcessCount") + " 个进程", null,
                        topMem != null ? "内存最高：" + topMem : "进程运行正常", "Top 5"));
            }
            case "host_network_inspect" -> {
                findings.add(makeFinding("host_network_inspect", "本机网络与网卡", r.getLevel(),
                        String.valueOf(raw.get("primaryIp")), null,
                        String.format("↓%.0f / ↑%.0f KB/s · 丢包 %s",
                                toDouble(raw.get("totalRxKbps"), 0),
                                toDouble(raw.get("totalTxKbps"), 0),
                                raw.get("totalErrorsAndDrops")),
                        r.getThresholdHint()));
            }
            case "host_system_overview" -> {
                findings.add(makeFinding("host_system_overview", "系统运行时长", r.getLevel(),
                        String.valueOf(raw.get("uptimeFormatted")), null,
                        raw.get("hostName") + " · " + raw.get("cpuModel"), r.getThresholdHint()));
            }
            default -> findings.add(makeFinding(r.getSkillKey(), r.getSkillName(), r.getLevel(),
                    r.getPrimaryValueText() != null ? r.getPrimaryValueText() : "-",
                    r.getPrimaryPercent(), r.getPlainSummary(), r.getThresholdHint()));
        }
    }

    private ReportFindingDto makeFinding(
            String key, String dimension, String level, String primaryValue,
            Double percent, String plainVerdict, String thresholdHint
    ) {
        String normalized = level != null ? level : "HEALTHY";
        boolean pass = "HEALTHY".equals(normalized);
        ReportFindingDto f = new ReportFindingDto();
        f.setSkillKey(key);
        f.setDimension(dimension);
        f.setLevel(normalized);
        f.setStatusBadge(resolveReferenceStatusLabel(key, normalized));
        f.setPrimaryValue(primaryValue);
        f.setPercent(percent);
        f.setPlainVerdict(plainVerdict);
        f.setThresholdHint(thresholdHint);
        f.setPriority("CRITICAL".equals(normalized) || "ERROR".equals(normalized) ? 1 : ("ATTENTION".equals(normalized) ? 2 : 3));
        return f;
    }

    private String resolveReferenceStatusLabel(String key, String level) {
        if ("HEALTHY".equals(level)) return "正常";
        if ("ERROR".equals(level)) return "采集异常";
        boolean severe = "CRITICAL".equals(level);
        return switch (key) {
            case "host_cpu_inspect" -> severe ? "CPU 高占用" : "偏高";
            case "host_cpu_load" -> severe ? "负载过高" : "负载偏高";
            case "host_memory_inspect" -> severe ? "内存高占用" : "内存偏高";
            case "host_swap_inspect" -> severe ? "Swap 过高" : "Swap 偏高";
            case "host_disk_inspect" -> severe ? "磁盘空间告急" : "空间偏紧";
            case "host_network_inspect" -> severe ? "网络不可达" : "丢包偏高";
            case "host_system_overview" -> "运行偏长";
            default -> severe ? "异常" : "预警";
        };
    }

    private void buildConciseRecommendations(
            List<SkillExecutionResult> results,
            Map<String, Object> processRaw,
            List<ReportRecommendationDto> recs
    ) {
        String topMemProc = extractTopProcess(processRaw, "topByMemory", "memoryMb", "MB");
        String topCpuProc = extractTopProcess(processRaw, "topByCpu", "cpuPercent", "%");

        for (SkillExecutionResult r : results) {
            if ("HEALTHY".equals(r.getLevel())) continue;
            switch (r.getSkillKey()) {
                case "host_cpu_inspect" -> recs.add(new ReportRecommendationDto(
                        "HIGH", "排查高 CPU 进程",
                        "优先检查 " + (topCpuProc != null ? topCpuProc : "高占用进程") + "，关闭无用的编译或后台任务。",
                        r.getPlainSummary()));
                case "host_memory_inspect" -> recs.add(new ReportRecommendationDto(
                        "HIGH", "释放本机内存",
                        "当前占用最高为 " + (topMemProc != null ? topMemProc : "高内存进程") + "，建议关闭闲置窗口或容器。",
                        r.getPlainSummary()));
                case "host_disk_inspect" -> recs.add(new ReportRecommendationDto(
                        "HIGH", "清理磁盘空间",
                        "清理下载目录、构建缓存或闲置镜像，建议保留 15% 以上可用空间。",
                        r.getPlainSummary()));
                case "host_network_inspect" -> recs.add(new ReportRecommendationDto(
                        "HIGH", "检查网络连接",
                        "核查 Wi-Fi/有线网卡及代理设置，确认无持续丢包。",
                        r.getPlainSummary()));
                case "host_system_overview" -> recs.add(new ReportRecommendationDto(
                        "MEDIUM", "择机重启本机",
                        "连续运行时间较长，建议空闲时重启释放系统缓存。",
                        r.getPlainSummary()));
                default -> recs.add(new ReportRecommendationDto(
                        "MEDIUM", "检查 " + r.getSkillName(),
                        "核查对应检查项输出并确认服务状态。",
                        r.getPlainSummary()));
            }
        }
        if (recs.isEmpty()) {
            recs.add(new ReportRecommendationDto(
                    "LOW", "运行状态良好",
                    "本机各项服务器指标均在正常范围，无需处理，保持常规巡检即可。",
                    "所有检查项通过。"));
        }
    }

    private String buildConciseTldr(List<ReportFindingDto> findings, long failCount) {
        int total = findings.size();
        if (failCount == 0) {
            return String.format("本次共巡检 %d 项服务器指标，各项均正常。", total);
        }
        long severeCount = findings.stream().filter(f -> "CRITICAL".equals(f.getLevel()) || "ERROR".equals(f.getLevel())).count();
        long warnCount = findings.stream().filter(f -> "ATTENTION".equals(f.getLevel())).count();
        List<String> failedNames = findings.stream()
                .filter(f -> !"HEALTHY".equals(f.getLevel()))
                .limit(3)
                .map(f -> f.getDimension() + " " + f.getPrimaryValue() + "（" + f.getStatusBadge() + "）")
                .toList();
        return String.format("本次共巡检 %d 项服务器指标，检出异常 %d 项（严重 %d · 预警 %d）：%s，其余正常。",
                total, failCount, severeCount, warnCount, String.join("、", failedNames));
    }

    private void enrichRecommendationsWithSopRag(List<ReportFindingDto> findings, List<ReportRecommendationDto> recs) {
        if (sopKnowledgeBaseService == null || findings == null) return;
        String anomalyQuery = findings.stream()
                .filter(f -> !"HEALTHY".equals(f.getLevel()))
                .map(f -> f.getDimension() + " " + f.getStatusBadge() + " " + f.getPlainVerdict())
                .reduce((a, b) -> a + " " + b)
                .orElse("");
        if (anomalyQuery.isBlank()) return;

        List<SopKnowledgeBaseService.SopMatch> matches = sopKnowledgeBaseService.retrieve(anomalyQuery, 2);
        for (SopKnowledgeBaseService.SopMatch m : matches) {
            boolean alreadyCovered = recs.stream().anyMatch(r -> r.getTitle().contains(m.entry().id()));
            if (!alreadyCovered) {
                recs.add(new ReportRecommendationDto(
                        "MEDIUM",
                        "SOP 参考 [" + m.entry().id() + "] " + m.entry().title(),
                        m.entry().remediation(),
                        m.entry().rootCausePattern()
                ));
            }
        }
    }

    private String enhanceSummaryWithLlm(LlmModel model, String userPrompt, List<ReportFindingDto> findings) {
        String systemPrompt = "你是本机巡检助手。用不超过 60 个汉字写一句结论：先说明共巡检几项、几项异常，再点出最关键的异常指标值。禁止编造数字，不要 Markdown。";
        String resp = llmClientService.chatCompletionAudited(
                model, systemPrompt, "指令：" + userPrompt + "\n指标：" + toJson(findings),
                "report-" + System.currentTimeMillis(), "report", "REPORT"
        ).content();
        if (resp.startsWith("{")) {
            try {
                JsonNode n = objectMapper.readTree(resp);
                if (n.has("summary")) return n.get("summary").asText();
            } catch (Exception ignored) {}
        }
        return resp.replace("\n", " ").trim();
    }

    private String buildMarkdown(
            String title, String hostName, String osInfo, String nowStr,
            List<ReportFindingDto> findings, String tldr,
            List<ReportRecommendationDto> recs, String modelUsed
    ) {
        long fail = findings.stream().filter(f -> !"HEALTHY".equals(f.getLevel())).count();
        long pass = findings.size() - fail;
        StringBuilder md = new StringBuilder();
        md.append("# ").append(title).append("\n\n");
        md.append(String.format("> 主机：`%s` ｜ 系统：%s ｜ 时间：%s ｜ 引擎：%s\n\n", hostName, osInfo, nowStr, modelUsed));
        md.append("## 一、巡检结论\n\n");
        md.append(String.format("- **评定**：%s（%d 项通过 / %d 项不通过）\n", fail == 0 ? "通过" : "异常", pass, fail));
        md.append("- **摘要**：").append(tldr).append("\n\n");
        md.append("## 二、服务器指标\n\n");
        md.append("| 指标 | 采集值 | 说明 | 状态 |\n| --- | --- | --- | --- |\n");
        for (ReportFindingDto f : findings) {
            md.append(String.format("| %s | %s | %s | %s |\n", f.getDimension(), f.getPrimaryValue(), f.getPlainVerdict(), f.getStatusBadge()));
        }
        md.append("\n## 三、处理建议\n\n");
        for (int i = 0; i < recs.size(); i++) {
            ReportRecommendationDto r = recs.get(i);
            md.append(String.format("%d. **%s**：%s\n", i + 1, r.getTitle(), r.getAction()));
        }
        return md.toString();
    }

    private String buildReportTitle(String prompt, String nowStr) {
        if (prompt != null) {
            if (prompt.contains("CPU") || prompt.contains("cpu")) return "本机 CPU 巡检报告 · " + nowStr;
            if (prompt.contains("内存")) return "本机内存巡检报告 · " + nowStr;
            if (prompt.contains("磁盘")) return "本机磁盘巡检报告 · " + nowStr;
            if (prompt.contains("网络")) return "本机网络巡检报告 · " + nowStr;
        }
        return "本机服务器巡检报告 · " + nowStr;
    }

    @SuppressWarnings("unchecked")
    private String extractTopProcess(Map<String, Object> processRaw, String listKey, String metricKey, String unit) {
        if (processRaw == null) return null;
        Object obj = processRaw.get(listKey);
        if (obj instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> m) {
            return m.get("name") + " (" + m.get(metricKey) + " " + unit + ")";
        }
        return null;
    }

    private double toDouble(Object v, double def) {
        if (v instanceof Number n) return n.doubleValue();
        try { return v != null ? Double.parseDouble(String.valueOf(v)) : def; } catch (Exception e) { return def; }
    }

    private int toInt(Object v, int def) {
        if (v instanceof Number n) return n.intValue();
        try { return v != null ? Integer.parseInt(String.valueOf(v)) : def; } catch (Exception e) { return def; }
    }

    private String toJson(Object o) {
        try { return objectMapper.writeValueAsString(o); } catch (Exception e) { return "[]"; }
    }
}
