package com.inspection.agent.controller;

import com.inspection.agent.entity.InspectionReport;
import com.inspection.agent.service.InspectionReportService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private final InspectionReportService reportService;

    public ReportController(InspectionReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping
    public List<InspectionReport> listRecent() {
        return reportService.listRecent();
    }

    @GetMapping("/{id}")
    public InspectionReport getById(@PathVariable Long id) {
        return reportService.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("巡检报告不存在: " + id));
    }

    @GetMapping("/{id}/compare")
    public Map<String, Object> compareWithPrevious(@PathVariable Long id) {
        return reportService.compareWithPrevious(id);
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> exportMarkdown(@PathVariable Long id) {
        InspectionReport report = reportService.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("巡检报告不存在: " + id));
        String md = report.getMarkdownContent() != null ? report.getMarkdownContent() : "# " + report.getTitle();
        String filename = "host-inspection-report-" + id + ".md";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .body(md.getBytes(StandardCharsets.UTF_8));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        reportService.deleteById(id);
        return Map.of("deleted", true, "id", id);
    }
}
