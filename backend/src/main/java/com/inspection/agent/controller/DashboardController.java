package com.inspection.agent.controller;

import com.inspection.agent.dto.HostSnapshotDto;
import com.inspection.agent.repository.LlmModelRepository;
import com.inspection.agent.repository.SkillDefinitionRepository;
import com.inspection.agent.service.InspectionReportService;
import com.inspection.agent.skill.HostMetricsCollector;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final HostMetricsCollector metricsCollector;
    private final SkillDefinitionRepository skillRepository;
    private final LlmModelRepository modelRepository;
    private final InspectionReportService reportService;

    public DashboardController(
            HostMetricsCollector metricsCollector,
            SkillDefinitionRepository skillRepository,
            LlmModelRepository modelRepository,
            InspectionReportService reportService
    ) {
        this.metricsCollector = metricsCollector;
        this.skillRepository = skillRepository;
        this.modelRepository = modelRepository;
        this.reportService = reportService;
    }

    @GetMapping("/snapshot")
    public HostSnapshotDto getLiveSnapshot() {
        return metricsCollector.collectDashboardSnapshot();
    }

    @GetMapping("/overview")
    public Map<String, Object> getOverview() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("snapshot", metricsCollector.collectDashboardSnapshot());
        res.put("totalSkills", skillRepository.count());
        res.put("enabledSkills", skillRepository.findByEnabledTrueOrderBySortOrderAscIdAsc().size());
        res.put("totalModels", modelRepository.count());
        res.put("defaultModel", modelRepository.findFirstByIsDefaultTrueAndEnabledTrue()
                .map(m -> Map.of("id", m.getId(), "name", m.getName(), "provider", m.getProvider()))
                .orElse(null));
        res.put("latestReport", reportService.findLatest().orElse(null));
        res.put("recentReportsCount", reportService.listRecent().size());
        return res;
    }
}
