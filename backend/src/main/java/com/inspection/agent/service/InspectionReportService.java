package com.inspection.agent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.agent.entity.InspectionReport;
import com.inspection.agent.repository.InspectionReportRepository;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class InspectionReportService {

    private final InspectionReportRepository reportRepository;
    private final ObjectMapper objectMapper;

    public InspectionReportService(InspectionReportRepository reportRepository, ObjectMapper objectMapper) {
        this.reportRepository = reportRepository;
        this.objectMapper = objectMapper;
    }

    public InspectionReport save(InspectionReport report) {
        return reportRepository.save(report);
    }

    public List<InspectionReport> listRecent() {
        return reportRepository.findTop30ByOrderByCreatedAtDesc();
    }

    public Optional<InspectionReport> findLatest() {
        return reportRepository.findFirstByOrderByCreatedAtDesc();
    }

    public Optional<InspectionReport> findById(Long id) {
        return reportRepository.findById(id);
    }

    public void deleteById(Long id) {
        reportRepository.deleteById(id);
    }

    public Map<String, Object> compareWithPrevious(Long reportId) {
        InspectionReport current = reportRepository.findById(reportId)
                .orElseThrow(() -> new IllegalArgumentException("报告不存在: " + reportId));
        Optional<InspectionReport> prevOpt = reportRepository.findFirstByIdLessThanOrderByIdDesc(reportId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("hasPrevious", prevOpt.isPresent());
        if (prevOpt.isEmpty()) {
            result.put("summary", "这是首次巡检记录，暂无历史基线可对比。");
            return result;
        }

        InspectionReport prev = prevOpt.get();
        int scoreDelta = current.getHealthScore() - prev.getHealthScore();
        Map<String, Object> currRaw = parseMap(current.getRawMetricsJson());
        Map<String, Object> prevRaw = parseMap(prev.getRawMetricsJson());

        List<Map<String, Object>> metricDiffs = new ArrayList<>();
        addDiff(metricDiffs, "CPU 占用率", "%",
                nestedDouble(currRaw, "host_cpu_inspect", "cpuUsagePercent"),
                nestedDouble(prevRaw, "host_cpu_inspect", "cpuUsagePercent"));
        addDiff(metricDiffs, "内存占用率", "%",
                nestedDouble(currRaw, "host_memory_inspect", "usagePercent"),
                nestedDouble(prevRaw, "host_memory_inspect", "usagePercent"));
        addDiff(metricDiffs, "磁盘占用率", "%",
                nestedDouble(currRaw, "host_disk_inspect", "usagePercent"),
                nestedDouble(prevRaw, "host_disk_inspect", "usagePercent"));

        result.put("previousReportId", prev.getId());
        result.put("previousCreatedAt", prev.getCreatedAt());
        result.put("previousHealthScore", prev.getHealthScore());
        result.put("scoreDelta", scoreDelta);
        result.put("metricDiffs", metricDiffs);
        result.put("summary", scoreDelta > 0
                ? "较上次巡检健康分提升 " + scoreDelta + " 分，状态有所改善。"
                : scoreDelta < 0
                ? "较上次巡检健康分下降 " + Math.abs(scoreDelta) + " 分，建议关注上升的指标。"
                : "与上次巡检健康分持平，系统状态稳定。");
        return result;
    }

    private void addDiff(List<Map<String, Object>> diffs, String label, String unit, Double curr, Double prev) {
        if (curr == null || prev == null) return;
        double delta = Math.round((curr - prev) * 10.0) / 10.0;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("unit", unit);
        m.put("current", curr);
        m.put("previous", prev);
        m.put("delta", delta);
        diffs.add(m);
    }

    @SuppressWarnings("unchecked")
    private Double nestedDouble(Map<String, Object> root, String key, String field) {
        Object sub = root.get(key);
        if (sub instanceof Map<?, ?> map && map.get(field) instanceof Number n) {
            return n.doubleValue();
        }
        return null;
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }
}
