package com.inspection.agent.skill;

import com.inspection.agent.dto.SkillExecutionResult;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Deterministic Log Template Clustering & Anomaly Compressor (simplified Drain-style normalization).
 * Compresses large operational logs (e.g. macOS/Linux/OpenSSH/App logs) into structured templates
 * and prioritized anomaly clusters so 7B local LLMs stay well within context window without hallucinating.
 */
@Component
public class LogAnomalyAnalyzer {

    private static final Pattern TIMESTAMP_PATTERN = Pattern.compile(
            "\\b\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:Z|[+-]\\d{2}:?\\d{2})?\\b"
                    + "|\\b(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\\s+\\d{1,2}\\s+\\d{2}:\\d{2}:\\d{2}\\b"
    );
    private static final Pattern IP_PORT_PATTERN = Pattern.compile("\\b\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d+)?\\b");
    private static final Pattern HEX_PATTERN = Pattern.compile("\\b0x[0-9a-fA-F]+\\b");
    private static final Pattern UUID_PATTERN = Pattern.compile("\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b");
    private static final Pattern PID_PATTERN = Pattern.compile("\\[\\d+\\]");
    private static final Pattern NUM_PATTERN = Pattern.compile("\\b\\d{2,}\\b");

    private static final Pattern ERROR_PATTERN = Pattern.compile(
            "(?i)\\b(error|fatal|critical|crit|panic|exception|outofmemoryerror|oom|segfault|killed process|"
                    + "connection refused|timed out|timeout|address already in use|bind failed|502 bad gateway|503 service|"
                    + "504 gateway|failed password|invalid user|authentication failure|corrupt|i/o error|no space left on device|"
                    + "disk full|broken pipe|deadlock|crash|unhandled)\\b"
    );
    private static final Pattern WARN_PATTERN = Pattern.compile(
            "(?i)\\b(warn|warning|deprecated|retry|retrying|slow query|high latency|throttl|disconnect|refused|"
                    + "permission denied|too many open files|swap|GC pause|full gc)\\b"
    );

    private final LocalFileSkillExecutor localFileExecutor;

    public LogAnomalyAnalyzer(LocalFileSkillExecutor localFileExecutor) {
        this.localFileExecutor = localFileExecutor;
    }

    public void execute(Map<String, Object> config, SkillExecutionResult result) throws IOException {
        String rawPath = config.get("path") != null ? String.valueOf(config.get("path")).trim() : "backend.log";
        int maxLines = Math.max(100, Math.min(toInt(config.get("maxLines"), 3000), 10000));
        String focusKeyword = config.get("keyword") != null ? String.valueOf(config.get("keyword")).trim() : "";

        Path file = localFileExecutor.resolvePath(rawPath, false);
        if (!Files.exists(file) || Files.isDirectory(file)) {
            throw new IllegalArgumentException("日志文件不存在或是目录：" + file);
        }
        long fileSize = Files.size(file);
        if (fileSize > 15 * 1024 * 1024) {
            throw new IllegalArgumentException("日志文件超过 15MB，请先指定拆分后的日志路径：" + file.getFileName());
        }

        List<String> allLines = Files.readAllLines(file, StandardCharsets.UTF_8);
        int startIdx = Math.max(0, allLines.size() - maxLines);
        List<String> scannedLines = allLines.subList(startIdx, allLines.size());

        long rawChars = 0;
        int errorLines = 0;
        int warnLines = 0;
        int infoLines = 0;

        Map<String, TemplateCluster> errorClusters = new LinkedHashMap<>();
        Map<String, TemplateCluster> warnClusters = new LinkedHashMap<>();
        Map<String, TemplateCluster> infoClusters = new LinkedHashMap<>();

        for (int i = 0; i < scannedLines.size(); i++) {
            String line = scannedLines.get(i);
            if (line == null || line.isBlank()) continue;
            rawChars += line.length() + 1;
            int lineNo = startIdx + i + 1;

            String template = normalizeToTemplate(line);
            boolean kwHit = !focusKeyword.isEmpty() && line.toLowerCase(Locale.ROOT).contains(focusKeyword.toLowerCase(Locale.ROOT));

            if (ERROR_PATTERN.matcher(line).find() || kwHit) {
                errorLines++;
                errorClusters.computeIfAbsent(template, k -> new TemplateCluster(k, line, lineNo)).increment(lineNo);
            } else if (WARN_PATTERN.matcher(line).find()) {
                warnLines++;
                warnClusters.computeIfAbsent(template, k -> new TemplateCluster(k, line, lineNo)).increment(lineNo);
            } else {
                infoLines++;
                infoClusters.computeIfAbsent(template, k -> new TemplateCluster(k, line, lineNo)).increment(lineNo);
            }
        }

        List<Map<String, Object>> topErrors = toTopClusterList(errorClusters, 8, focusKeyword);
        List<Map<String, Object>> topWarns = toTopClusterList(warnClusters, 5, focusKeyword);
        List<Map<String, Object>> topInfos = toTopClusterList(infoClusters, 3, "");

        String compactSummary = buildCompactDigest(file.getFileName().toString(), scannedLines.size(),
                errorLines, warnLines, infoLines, topErrors, topWarns);

        long compressedChars = compactSummary.length();
        double compressionPct = rawChars > 0
                ? Math.max(0.0, Math.round((1.0 - (compressedChars * 1.0 / rawChars)) * 1000.0) / 10.0)
                : 0.0;

        int uniqueTemplates = errorClusters.size() + warnClusters.size() + infoClusters.size();
        String level = errorLines >= 5 ? "CRITICAL" : (errorLines > 0 || warnLines >= 10 ? "ATTENTION" : "HEALTHY");

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("action", "log_analyze");
        raw.put("path", file.toString());
        raw.put("totalLinesScanned", scannedLines.size());
        raw.put("uniqueTemplates", uniqueTemplates);
        raw.put("errorCount", errorLines);
        raw.put("warnCount", warnLines);
        raw.put("infoCount", infoLines);
        raw.put("rawChars", rawChars);
        raw.put("compressedChars", compressedChars);
        raw.put("compressionRatioPercent", compressionPct);
        raw.put("topErrorTemplates", topErrors);
        raw.put("topWarnTemplates", topWarns);
        raw.put("topNormalTemplates", topInfos);
        raw.put("compactDigest", compactSummary);

        result.setLevel(level);
        result.setPrimaryValueText(errorLines + " 错误 / " + warnLines + " 警告");
        result.setThresholdHint(String.format("压缩率 %.1f%%（%d 行 → %d 模板）", compressionPct, scannedLines.size(), uniqueTemplates));
        result.setHeadline("HEALTHY".equals(level) ? "日志无异常" : "检出异常日志");
        result.setPlainSummary(String.format(
                "扫描 %s 共 %d 行，聚合为 %d 个模板（压缩 %.1f%%）：错误 %d 条、警告 %d 条",
                file.getFileName(), scannedLines.size(), uniqueTemplates, compressionPct, errorLines, warnLines));
        result.setRawData(raw);
    }

    public String normalizeToTemplate(String line) {
        String s = line.trim();
        s = TIMESTAMP_PATTERN.matcher(s).replaceAll("<TS>");
        s = UUID_PATTERN.matcher(s).replaceAll("<UUID>");
        s = IP_PORT_PATTERN.matcher(s).replaceAll("<IP>");
        s = HEX_PATTERN.matcher(s).replaceAll("<HEX>");
        s = PID_PATTERN.matcher(s).replaceAll("[<PID>]");
        s = NUM_PATTERN.matcher(s).replaceAll("<NUM>");
        if (s.length() > 160) {
            s = s.substring(0, 160);
        }
        return s;
    }

    private List<Map<String, Object>> toTopClusterList(
            Map<String, TemplateCluster> clusters,
            int limit,
            String focusKeyword
    ) {
        return clusters.values().stream()
                .sorted(Comparator.comparingInt(TemplateCluster::getCount).reversed())
                .limit(limit)
                .map(c -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("template", c.template);
                    m.put("count", c.count);
                    m.put("firstLine", c.firstLine);
                    m.put("lastLine", c.lastLine);
                    String sample = c.sample;
                    if (focusKeyword != null && !focusKeyword.isBlank()) {
                        int idx = sample.toLowerCase(Locale.ROOT).indexOf(focusKeyword.toLowerCase(Locale.ROOT));
                        if (idx >= 0) {
                            sample = localFileExecutor.extractContextSnippet(sample, idx, focusKeyword.length());
                        }
                    } else if (sample.length() > 180) {
                        sample = sample.substring(0, 180) + "...";
                    }
                    m.put("sample", sample);
                    return m;
                })
                .toList();
    }

    private String buildCompactDigest(
            String fileName,
            int totalLines,
            int errorLines,
            int warnLines,
            int infoLines,
            List<Map<String, Object>> topErrors,
            List<Map<String, Object>> topWarns
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("日志 %s（扫描 %d 行：错误 %d / 警告 %d / 正常 %d）\n",
                fileName, totalLines, errorLines, warnLines, infoLines));
        if (!topErrors.isEmpty()) {
            sb.append("【核心异常模板 Top】\n");
            for (Map<String, Object> e : topErrors) {
                sb.append(String.format("- [出现 %s 次 | 第 %s 行] %s\n",
                        e.get("count"), e.get("firstLine"), e.get("sample")));
            }
        }
        if (!topWarns.isEmpty()) {
            sb.append("【核心警告模板 Top】\n");
            for (Map<String, Object> w : topWarns) {
                sb.append(String.format("- [出现 %s 次 | 第 %s 行] %s\n",
                        w.get("count"), w.get("firstLine"), w.get("sample")));
            }
        }
        if (topErrors.isEmpty() && topWarns.isEmpty()) {
            sb.append("未检出异常或警告日志，所有扫描行均为正常信息日志。\n");
        }
        return sb.toString();
    }

    private int toInt(Object v, int def) {
        if (v instanceof Number n) return n.intValue();
        try {
            return v != null ? Integer.parseInt(String.valueOf(v).trim()) : def;
        } catch (Exception e) {
            return def;
        }
    }

    private static class TemplateCluster {
        final String template;
        final String sample;
        final int firstLine;
        int lastLine;
        int count = 0;

        TemplateCluster(String template, String sample, int firstLine) {
            this.template = template;
            this.sample = sample;
            this.firstLine = firstLine;
            this.lastLine = firstLine;
        }

        void increment(int lineNo) {
            this.count++;
            this.lastLine = lineNo;
        }

        int getCount() {
            return count;
        }
    }
}
