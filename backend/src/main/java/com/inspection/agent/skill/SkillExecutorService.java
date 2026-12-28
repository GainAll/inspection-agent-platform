package com.inspection.agent.skill;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.agent.dto.SkillExecutionResult;
import com.inspection.agent.entity.SkillDefinition;
import com.inspection.agent.service.SopKnowledgeBaseService;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

@Service
public class SkillExecutorService {

    private static final Set<String> TRUSTED_CONFIG_KEYS = Set.of(
            "metric", "command", "action", "warnThreshold", "criticalThreshold", "errorWarnCount", "uptimeWarnDays"
    );
    private static final Set<String> ALLOWED_LOCAL_FILE_ARGS = Set.of(
            "path", "directory", "pattern", "keyword", "startLine", "maxLines", "limit", "showHidden", "content", "append"
    );
    private static final Set<String> ALLOWED_LOG_ARGS = Set.of("path", "maxLines", "keyword");
    private static final Set<String> ALLOWED_RAG_ARGS = Set.of("query", "topK");
    private static final Set<String> ALLOWED_OSHI_ARGS = Set.of("topN");
    private static final Set<String> BLOCKED_HTTP_HOSTS = Set.of(
            "169.254.169.254", "metadata.google.internal", "100.100.100.200"
    );

    private final HostMetricsCollector collector;
    private final WhitelistCommandGuard commandGuard;
    private final LocalFileSkillExecutor localFileSkillExecutor;
    private final LogAnomalyAnalyzer logAnomalyAnalyzer;
    private final SopKnowledgeBaseService sopKnowledgeBaseService;
    private final ObjectMapper objectMapper;

    public SkillExecutorService(
            HostMetricsCollector collector,
            WhitelistCommandGuard commandGuard,
            LocalFileSkillExecutor localFileSkillExecutor,
            LogAnomalyAnalyzer logAnomalyAnalyzer,
            SopKnowledgeBaseService sopKnowledgeBaseService,
            ObjectMapper objectMapper
    ) {
        this.collector = collector;
        this.commandGuard = commandGuard;
        this.localFileSkillExecutor = localFileSkillExecutor;
        this.logAnomalyAnalyzer = logAnomalyAnalyzer;
        this.sopKnowledgeBaseService = sopKnowledgeBaseService;
        this.objectMapper = objectMapper;
    }

    public SkillExecutionResult execute(SkillDefinition skill, Map<String, Object> runtimeArgs) {
        long start = System.currentTimeMillis();
        SkillExecutionResult result = new SkillExecutionResult();
        result.setSkillKey(skill.getSkillKey());
        result.setSkillName(skill.getName());
        result.setCategory(skill.getCategory());

        try {
            Map<String, Object> config = parseJsonMap(skill.getConfigJson());
            mergeSafeRuntimeArgs(skill.getExecutionType(), config, runtimeArgs);
            switch (skill.getExecutionType()) {
                case "BUILTIN_OSHI" -> executeBuiltinOshi(config, result);
                case "LOCAL_FILE" -> localFileSkillExecutor.execute(config, result);
                case "LOG_ANALYZE" -> logAnomalyAnalyzer.execute(config, result);
                case "RAG_SOP" -> executeRagSop(config, result);
                case "READONLY_SHELL" -> executeReadonlyShell(config, skill.getTimeoutMs(), result);
                case "HTTP_GET" -> executeHttpGet(config, skill.getTimeoutMs(), result);
                default -> throw new IllegalArgumentException("不支持的 Skill 执行类型: " + skill.getExecutionType());
            }
            result.setSuccess(true);
        } catch (Exception e) {
            result.setSuccess(false);
            result.setLevel("ERROR");
            result.setHeadline("执行失败");
            result.setPlainSummary(e.getMessage());
            result.setErrorMessage(e.getMessage());
        } finally {
            result.setDurationMs(System.currentTimeMillis() - start);
        }
        return result;
    }

    /**
     * Strict parameter isolation: untrusted runtimeArgs from LLM can NEVER overwrite
     * trusted SkillDefinition config keys (command, action, metric, thresholds, or preset url).
     */
    private void mergeSafeRuntimeArgs(String execType, Map<String, Object> config, Map<String, Object> runtimeArgs) {
        if (runtimeArgs == null || runtimeArgs.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Object> entry : runtimeArgs.entrySet()) {
            String key = entry.getKey();
            if (key == null || entry.getValue() == null || TRUSTED_CONFIG_KEYS.contains(key)) {
                continue;
            }
            if ("LOCAL_FILE".equals(execType) && ALLOWED_LOCAL_FILE_ARGS.contains(key)) {
                config.put(key, entry.getValue());
            } else if ("LOG_ANALYZE".equals(execType) && ALLOWED_LOG_ARGS.contains(key)) {
                config.put(key, entry.getValue());
            } else if ("RAG_SOP".equals(execType) && ALLOWED_RAG_ARGS.contains(key)) {
                config.put(key, entry.getValue());
            } else if ("BUILTIN_OSHI".equals(execType) && ALLOWED_OSHI_ARGS.contains(key)) {
                config.put(key, entry.getValue());
            } else if ("HTTP_GET".equals(execType) && "url".equals(key)) {
                String presetUrl = config.get("url") != null ? String.valueOf(config.get("url")).trim() : "";
                if (presetUrl.isEmpty()) {
                    config.put("url", entry.getValue());
                }
            }
        }
    }

    private void executeRagSop(Map<String, Object> config, SkillExecutionResult result) {
        String query = config.get("query") != null ? String.valueOf(config.get("query")).trim() : "";
        int topK = Math.max(1, Math.min(toInt(config.get("topK"), 2), 5));
        List<SopKnowledgeBaseService.SopMatch> matches = sopKnowledgeBaseService.retrieve(query, topK);

        List<Map<String, Object>> hitList = new ArrayList<>();
        for (SopKnowledgeBaseService.SopMatch m : matches) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", m.entry().id());
            item.put("domain", m.entry().domain());
            item.put("title", m.entry().title());
            item.put("score", m.score());
            item.put("rootCausePattern", m.entry().rootCausePattern());
            item.put("remediation", m.entry().remediation());
            hitList.add(item);
        }

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("action", "rag_sop");
        raw.put("query", query);
        raw.put("count", hitList.size());
        raw.put("matches", hitList);

        result.setLevel("HEALTHY");
        result.setPrimaryValueText("命中 " + hitList.size() + " 篇 SOP");
        result.setThresholdHint("本机排障知识库");
        result.setHeadline("知识库检索完成");
        result.setPlainSummary(hitList.isEmpty()
                ? "未检索到匹配的通用排障 SOP"
                : "检索到 " + hitList.size() + " 篇 SOP：" + hitList.get(0).get("title"));
        result.setRawData(raw);
    }

    private void executeBuiltinOshi(Map<String, Object> config, SkillExecutionResult result) {
        String metric = String.valueOf(config.getOrDefault("metric", "cpu"));
        switch (metric) {
            case "cpu" -> {
                Map<String, Object> raw = collector.collectCpuMetrics();
                double usage = toDouble(raw.get("cpuUsagePercent"), 0);
                double load1 = toDouble(raw.get("loadAvg1m"), 0);
                int cores = toInt(raw.get("logicalCores"), 1);
                double warn = toDouble(config.get("warnThreshold"), 70);
                double critical = toDouble(config.get("criticalThreshold"), 88);

                String level = evaluateLevel(usage, warn, critical);
                if ("HEALTHY".equals(level) && load1 > cores * 1.2) {
                    level = "ATTENTION";
                }
                result.setLevel(level);
                result.setPrimaryPercent(usage);
                result.setPrimaryValueText(usage + "%");
                result.setThresholdHint(String.format("阈值 ≤%.0f%%", warn));
                result.setHeadline("HEALTHY".equals(level) ? "通过" : "不通过");
                result.setPlainSummary("HEALTHY".equals(level)
                        ? String.format("占用 %.1f%%（%d 核，负载 %.2f），正常", usage, cores, load1)
                        : String.format("占用 %.1f%%（%d 核，负载 %.2f），超出 %.0f%% 阈值", usage, cores, load1, warn));
                result.setRawData(raw);
            }
            case "memory" -> {
                Map<String, Object> raw = collector.collectMemoryMetrics();
                double usage = toDouble(raw.get("usagePercent"), 0);
                double usedGb = toDouble(raw.get("usedGb"), 0);
                double totalGb = toDouble(raw.get("totalGb"), 0);
                double availGb = toDouble(raw.get("availableGb"), 0);
                double swapUsedGb = toDouble(raw.get("swapUsedGb"), 0);
                double warn = toDouble(config.get("warnThreshold"), 75);
                double critical = toDouble(config.get("criticalThreshold"), 90);

                String level = evaluateLevel(usage, warn, critical);
                result.setLevel(level);
                result.setPrimaryPercent(usage);
                result.setPrimaryValueText(String.format("%.1f%% (%.1f/%.1f GB)", usage, usedGb, totalGb));
                result.setThresholdHint(String.format("阈值 ≤%.0f%%", warn));
                result.setHeadline("HEALTHY".equals(level) ? "通过" : "不通过");
                result.setPlainSummary("HEALTHY".equals(level)
                        ? String.format("已用 %.1f/%.1f GB（%.1f%%），正常", usedGb, totalGb, usage)
                        : String.format("已用 %.1f/%.1f GB（%.1f%%），超出 %.0f%% 阈值", usedGb, totalGb, usage, warn));
                result.setRawData(raw);
            }
            case "disk" -> {
                Map<String, Object> raw = collector.collectDiskMetrics();
                double usage = toDouble(raw.get("usagePercent"), 0);
                double freeGb = toDouble(raw.get("freeGb"), 0);
                double totalGb = toDouble(raw.get("totalGb"), 0);
                double warn = toDouble(config.get("warnThreshold"), 78);
                double critical = toDouble(config.get("criticalThreshold"), 90);

                String level = evaluateLevel(usage, warn, critical);
                if (freeGb < 15 && "HEALTHY".equals(level)) {
                    level = "ATTENTION";
                }
                result.setLevel(level);
                result.setPrimaryPercent(usage);
                result.setPrimaryValueText(String.format("%.1f%% (剩余 %.1f GB)", usage, freeGb));
                result.setThresholdHint(String.format("阈值 ≤%.0f%%", warn));
                result.setHeadline("HEALTHY".equals(level) ? "通过" : "不通过");
                result.setPlainSummary("HEALTHY".equals(level)
                        ? String.format("已用 %.1f%%，剩余 %.1f GB，正常", usage, freeGb)
                        : String.format("已用 %.1f%%，剩余 %.1f GB，超出 %.0f%% 阈值", usage, freeGb, warn));
                result.setRawData(raw);
            }
            case "process" -> {
                int topN = toInt(config.get("topN"), 5);
                Map<String, Object> raw = collector.collectTopProcesses(topN);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> topMem = (List<Map<String, Object>>) raw.get("topByMemory");
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> topCpu = (List<Map<String, Object>>) raw.get("topByCpu");

                String topMemName = topMem != null && !topMem.isEmpty()
                        ? topMem.get(0).get("name") + " (" + topMem.get(0).get("memoryMb") + " MB)" : "无";
                String topCpuName = topCpu != null && !topCpu.isEmpty()
                        ? topCpu.get(0).get("name") + " (" + topCpu.get(0).get("cpuPercent") + "%)" : "无";

                result.setLevel("HEALTHY");
                result.setPrimaryValueText(raw.get("totalProcessCount") + " 个进程");
                result.setThresholdHint("Top " + topN + " 进程");
                result.setHeadline("通过");
                result.setPlainSummary("共 " + raw.get("totalProcessCount") + " 个进程，内存最高 " + topMemName);
                result.setRawData(raw);
            }
            case "network" -> {
                Map<String, Object> raw = collector.collectNetworkMetrics();
                int activeCount = toInt(raw.get("activeInterfaceCount"), 0);
                long errors = toLong(raw.get("totalErrorsAndDrops"), 0);
                long errWarn = toLong(config.get("errorWarnCount"), 100);
                String level = activeCount == 0 ? "CRITICAL" : (errors > errWarn ? "ATTENTION" : "HEALTHY");

                result.setLevel(level);
                result.setPrimaryValueText(String.valueOf(raw.get("primaryIp")));
                result.setThresholdHint("活跃网卡 ≥ 1，丢包 ≤ " + errWarn);
                result.setHeadline("HEALTHY".equals(level) ? "通过" : "不通过");
                result.setPlainSummary(String.format(
                        "%s · ↓%.0f / ↑%.0f KB/s · 丢包 %d",
                        raw.get("primaryIp"),
                        toDouble(raw.get("totalRxKbps"), 0),
                        toDouble(raw.get("totalTxKbps"), 0),
                        errors
                ));
                result.setRawData(raw);
            }
            case "system" -> {
                Map<String, Object> raw = collector.collectSystemOverview();
                double uptimeDays = toDouble(raw.get("uptimeDays"), 0);
                double warnDays = toDouble(config.get("uptimeWarnDays"), 30);
                String level = uptimeDays >= warnDays ? "ATTENTION" : "HEALTHY";

                result.setLevel(level);
                result.setPrimaryValueText(String.valueOf(raw.get("uptimeFormatted")));
                result.setThresholdHint("建议 ≤ " + (int) warnDays + " 天");
                result.setHeadline("HEALTHY".equals(level) ? "通过" : "不通过");
                result.setPlainSummary("已运行 " + raw.get("uptimeFormatted") + "（" + raw.get("hostName") + "）");
                result.setRawData(raw);
            }
            default -> throw new IllegalArgumentException("未知的内置采集指标: " + metric);
        }
    }

    private void executeReadonlyShell(Map<String, Object> config, Integer timeoutMs, SkillExecutionResult result) throws Exception {
        String command = String.valueOf(config.getOrDefault("command", "")).trim();
        List<String> cmdParts = commandGuard.validateAndParse(command);

        ProcessBuilder pb = new ProcessBuilder(cmdParts);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        int waitMs = timeoutMs != null && timeoutMs > 0 ? timeoutMs : 5000;

        // Drain stdout/stderr concurrently BEFORE waitFor to prevent OS pipe buffer deadlock
        CompletableFuture<String> outputFuture = CompletableFuture.supplyAsync(() -> {
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int lines = 0;
                while ((line = reader.readLine()) != null) {
                    if (lines < 40) {
                        if (lines > 0) output.append("\n");
                        output.append(line);
                    }
                    lines++;
                }
            } catch (Exception ignored) {
            }
            return output.toString().trim();
        });

        boolean finished = process.waitFor(waitMs, TimeUnit.MILLISECONDS);
        if (!finished) {
            process.destroyForcibly();
            outputFuture.cancel(true);
            throw new RuntimeException("只读命令执行超时（>" + waitMs + "ms）");
        }
        String text = outputFuture.get(2, TimeUnit.SECONDS);
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("command", command);
        raw.put("exitCode", process.exitValue());
        raw.put("output", text);

        result.setLevel(process.exitValue() == 0 ? "HEALTHY" : "ATTENTION");
        result.setPrimaryValueText("Exit " + process.exitValue());
        result.setThresholdHint("已通过只读白名单校验");
        result.setHeadline("只读命令采集完成");
        result.setPlainSummary(text.length() > 140 ? text.substring(0, 140) + "..." : text);
        result.setRawData(raw);
    }

    private void executeHttpGet(Map<String, Object> config, Integer timeoutMs, SkillExecutionResult result) {
        String url = String.valueOf(config.getOrDefault("url", "")).trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException("HTTP Skill 仅支持 http:// 或 https:// 地址");
        }
        URI uri = URI.create(url);
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        if (host.isEmpty() || BLOCKED_HTTP_HOSTS.contains(host)) {
            throw new SecurityException("安全拦截：禁止探测云元数据或非法主机地址 " + url);
        }

        int waitMs = timeoutMs != null && timeoutMs > 0 ? Math.min(timeoutMs, 10000) : 5000;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Math.min(3000, waitMs));
        factory.setReadTimeout(waitMs);
        if ("127.0.0.1".equals(host) || "localhost".equals(host)) {
            factory.setProxy(Proxy.NO_PROXY);
        }
        RestClient httpClient = RestClient.builder().requestFactory(factory).build();

        long start = System.currentTimeMillis();
        String body = httpClient.get()
                .uri(uri)
                .retrieve()
                .body(String.class);
        long latency = System.currentTimeMillis() - start;

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("url", url);
        raw.put("latencyMs", latency);
        raw.put("bodyPreview", body != null && body.length() > 300 ? body.substring(0, 300) + "..." : body);

        result.setLevel(latency > 2000 ? "ATTENTION" : "HEALTHY");
        result.setPrimaryValueText(latency + " ms");
        result.setThresholdHint("接口响应期望 < 2000ms");
        result.setHeadline("HTTP 探活正常");
        result.setPlainSummary("成功访问 " + url + "，耗时 " + latency + " ms。");
        result.setRawData(raw);
    }

    private String evaluateLevel(double value, double warn, double critical) {
        if (value >= critical) return "CRITICAL";
        if (value >= warn) return "ATTENTION";
        return "HEALTHY";
    }

    private String levelToChinese(String level, String label) {
        return switch (level) {
            case "CRITICAL" -> label + "告警";
            case "ATTENTION" -> label + "偏高";
            default -> label + "平稳";
        };
    }

    private Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private double toDouble(Object v, double def) {
        if (v instanceof Number n) return n.doubleValue();
        try { return v != null ? Double.parseDouble(String.valueOf(v)) : def; } catch (Exception e) { return def; }
    }

    private int toInt(Object v, int def) {
        if (v instanceof Number n) return n.intValue();
        try { return v != null ? Integer.parseInt(String.valueOf(v)) : def; } catch (Exception e) { return def; }
    }

    private long toLong(Object v, long def) {
        if (v instanceof Number n) return n.longValue();
        try { return v != null ? Long.parseLong(String.valueOf(v)) : def; } catch (Exception e) { return def; }
    }
}
