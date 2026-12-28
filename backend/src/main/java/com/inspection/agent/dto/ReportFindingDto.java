package com.inspection.agent.dto;

public class ReportFindingDto {
    private String skillKey;
    private String dimension;      // CPU 算力, 内存资源, 磁盘容量, 活跃进程, 网络链路, 系统概览
    private String level;          // CRITICAL, ATTENTION, HEALTHY
    private String statusBadge;    // 需立即处理 / 建议关注 / 运行平稳
    private String primaryValue;   // e.g. "28.4%"
    private Double percent;        // 0-100 for progress bar (nullable)
    private String plainVerdict;   // Low cognitive load 1-sentence human explanation
    private String thresholdHint;  // e.g. "警戒线 70% / 严重线 88%"
    private int priority;          // Lower = displayed higher (CRITICAL=1, ATTENTION=2, HEALTHY=3)

    public String getSkillKey() { return skillKey; }
    public void setSkillKey(String skillKey) { this.skillKey = skillKey; }
    public String getDimension() { return dimension; }
    public void setDimension(String dimension) { this.dimension = dimension; }
    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }
    public String getStatusBadge() { return statusBadge; }
    public void setStatusBadge(String statusBadge) { this.statusBadge = statusBadge; }
    public String getPrimaryValue() { return primaryValue; }
    public void setPrimaryValue(String primaryValue) { this.primaryValue = primaryValue; }
    public Double getPercent() { return percent; }
    public void setPercent(Double percent) { this.percent = percent; }
    public String getPlainVerdict() { return plainVerdict; }
    public void setPlainVerdict(String plainVerdict) { this.plainVerdict = plainVerdict; }
    public String getThresholdHint() { return thresholdHint; }
    public void setThresholdHint(String thresholdHint) { this.thresholdHint = thresholdHint; }
    public int getPriority() { return priority; }
    public void setPriority(int priority) { this.priority = priority; }
}
