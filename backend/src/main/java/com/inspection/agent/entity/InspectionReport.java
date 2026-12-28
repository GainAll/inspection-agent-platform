package com.inspection.agent.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "inspection_report")
public class InspectionReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "host_name", length = 120)
    private String hostName;

    @Column(name = "os_info", length = 200)
    private String osInfo;

    @Column(name = "trigger_type", length = 40)
    private String triggerType = "AGENT_CHAT";

    @Column(name = "model_used", length = 100)
    private String modelUsed;

    @Column(name = "health_score", nullable = false)
    private Integer healthScore;

    @Column(name = "health_level", nullable = false, length = 20)
    private String healthLevel; // HEALTHY, ATTENTION, CRITICAL

    @Column(name = "tldr_summary", nullable = false, columnDefinition = "TEXT")
    private String tldrSummary;

    @Column(name = "findings_json", columnDefinition = "LONGTEXT")
    private String findingsJson;

    @Column(name = "recommendations_json", columnDefinition = "LONGTEXT")
    private String recommendationsJson;

    @Column(name = "raw_metrics_json", columnDefinition = "LONGTEXT")
    private String rawMetricsJson;

    @Column(name = "execution_steps_json", columnDefinition = "LONGTEXT")
    private String executionStepsJson;

    @Column(name = "markdown_content", columnDefinition = "LONGTEXT")
    private String markdownContent;

    @Column(name = "duration_ms")
    private Long durationMs = 0L;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getHostName() { return hostName; }
    public void setHostName(String hostName) { this.hostName = hostName; }
    public String getOsInfo() { return osInfo; }
    public void setOsInfo(String osInfo) { this.osInfo = osInfo; }
    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String triggerType) { this.triggerType = triggerType; }
    public String getModelUsed() { return modelUsed; }
    public void setModelUsed(String modelUsed) { this.modelUsed = modelUsed; }
    public Integer getHealthScore() { return healthScore; }
    public void setHealthScore(Integer healthScore) { this.healthScore = healthScore; }
    public String getHealthLevel() { return healthLevel; }
    public void setHealthLevel(String healthLevel) { this.healthLevel = healthLevel; }
    public String getTldrSummary() { return tldrSummary; }
    public void setTldrSummary(String tldrSummary) { this.tldrSummary = tldrSummary; }
    public String getFindingsJson() { return findingsJson; }
    public void setFindingsJson(String findingsJson) { this.findingsJson = findingsJson; }
    public String getRecommendationsJson() { return recommendationsJson; }
    public void setRecommendationsJson(String recommendationsJson) { this.recommendationsJson = recommendationsJson; }
    public String getRawMetricsJson() { return rawMetricsJson; }
    public void setRawMetricsJson(String rawMetricsJson) { this.rawMetricsJson = rawMetricsJson; }
    public String getExecutionStepsJson() { return executionStepsJson; }
    public void setExecutionStepsJson(String executionStepsJson) { this.executionStepsJson = executionStepsJson; }
    public String getMarkdownContent() { return markdownContent; }
    public void setMarkdownContent(String markdownContent) { this.markdownContent = markdownContent; }
    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
