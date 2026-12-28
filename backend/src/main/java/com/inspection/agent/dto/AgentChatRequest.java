package com.inspection.agent.dto;

import java.util.List;

public class AgentChatRequest {
    private String sessionId;
    private String message;
    private Long modelId;
    private String triggerType; // ONE_CLICK, AGENT_CHAT, QUICK_CHECK, SCHEDULED
    private List<String> forceSkills;
    private String evalMode; // FULL (default) or BASELINE (for ablation benchmark)

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public Long getModelId() { return modelId; }
    public void setModelId(Long modelId) { this.modelId = modelId; }
    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String triggerType) { this.triggerType = triggerType; }
    public List<String> getForceSkills() { return forceSkills; }
    public void setForceSkills(List<String> forceSkills) { this.forceSkills = forceSkills; }
    public String getEvalMode() { return evalMode; }
    public void setEvalMode(String evalMode) { this.evalMode = evalMode; }
}
