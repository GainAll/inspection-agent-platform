package com.inspection.agent.dto;

public class ReportRecommendationDto {
    private String priority;   // HIGH, MEDIUM, LOW
    private String title;      // Short action title
    private String action;     // Concrete, safe step for the human
    private String reason;     // Why it matters in plain language

    public ReportRecommendationDto() {}

    public ReportRecommendationDto(String priority, String title, String action, String reason) {
        this.priority = priority;
        this.title = title;
        this.action = action;
        this.reason = reason;
    }

    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
