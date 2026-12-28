package com.inspection.agent.dto;

import java.util.Map;

public class SkillExecutionResult {
    private String skillKey;
    private String skillName;
    private String category;
    private boolean success;
    private String level; // HEALTHY, ATTENTION, CRITICAL, ERROR
    private String headline;
    private String plainSummary;
    private Double primaryPercent;
    private String primaryValueText;
    private String thresholdHint;
    private long durationMs;
    private Map<String, Object> rawData;
    private String errorMessage;

    public String getSkillKey() { return skillKey; }
    public void setSkillKey(String skillKey) { this.skillKey = skillKey; }
    public String getSkillName() { return skillName; }
    public void setSkillName(String skillName) { this.skillName = skillName; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }
    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }
    public String getHeadline() { return headline; }
    public void setHeadline(String headline) { this.headline = headline; }
    public String getPlainSummary() { return plainSummary; }
    public void setPlainSummary(String plainSummary) { this.plainSummary = plainSummary; }
    public Double getPrimaryPercent() { return primaryPercent; }
    public void setPrimaryPercent(Double primaryPercent) { this.primaryPercent = primaryPercent; }
    public String getPrimaryValueText() { return primaryValueText; }
    public void setPrimaryValueText(String primaryValueText) { this.primaryValueText = primaryValueText; }
    public String getThresholdHint() { return thresholdHint; }
    public void setThresholdHint(String thresholdHint) { this.thresholdHint = thresholdHint; }
    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
    public Map<String, Object> getRawData() { return rawData; }
    public void setRawData(Map<String, Object> rawData) { this.rawData = rawData; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
}
