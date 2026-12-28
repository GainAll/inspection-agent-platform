package com.inspection.agent.dto;

import java.util.Map;

public class AgentStepEvent {
    private String stepId;
    private String type;      // PLAN, SKILL_START, SKILL_DONE, SYNTHESIS_START, SYNTHESIS_DONE, ERROR
    private String title;
    private String skillKey;
    private String skillName;
    private String status;    // running, success, warning, error
    private String summary;
    private String command;
    private Long durationMs;
    private Map<String, Object> detail;

    public static AgentStepEvent of(String stepId, String type, String title, String status, String summary) {
        AgentStepEvent e = new AgentStepEvent();
        e.setStepId(stepId);
        e.setType(type);
        e.setTitle(title);
        e.setStatus(status);
        e.setSummary(summary);
        return e;
    }

    public String getStepId() { return stepId; }
    public void setStepId(String stepId) { this.stepId = stepId; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSkillKey() { return skillKey; }
    public void setSkillKey(String skillKey) { this.skillKey = skillKey; }
    public String getSkillName() { return skillName; }
    public void setSkillName(String skillName) { this.skillName = skillName; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getCommand() { return command; }
    public void setCommand(String command) { this.command = command; }
    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }
    public Map<String, Object> getDetail() { return detail; }
    public void setDetail(Map<String, Object> detail) { this.detail = detail; }
}
