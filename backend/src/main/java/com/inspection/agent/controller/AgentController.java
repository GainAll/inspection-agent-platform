package com.inspection.agent.controller;

import com.inspection.agent.dto.AgentChatRequest;
import com.inspection.agent.entity.ChatMessage;
import com.inspection.agent.repository.ChatMessageRepository;
import com.inspection.agent.service.AgentOrchestratorService;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final AgentOrchestratorService orchestratorService;
    private final ChatMessageRepository chatMessageRepository;

    public AgentController(
            AgentOrchestratorService orchestratorService,
            ChatMessageRepository chatMessageRepository
    ) {
        this.orchestratorService = orchestratorService;
        this.chatMessageRepository = chatMessageRepository;
    }

    @GetMapping("/presets")
    public List<Map<String, Object>> getPresets() {
        return List.of(
                Map.of(
                        "id", "full-health-report",
                        "label", "巡检本机服务器",
                        "badge", "推荐",
                        "description", "检查全部本机服务器指标并生成报告",
                        "prompt", "巡检本机服务器，生成标准服务器指标报告",
                        "triggerType", "ONE_CLICK"
                ),
                Map.of(
                        "id", "cpu-process-check",
                        "label", "排查 CPU 与进程",
                        "badge", "CPU",
                        "description", "检查 CPU 利用率、负载与高占用进程",
                        "prompt", "检查本机 CPU 占用与高负载进程",
                        "triggerType", "QUICK_CHECK"
                ),
                Map.of(
                        "id", "memory-diagnosis",
                        "label", "诊断内存占用",
                        "badge", "内存",
                        "description", "检查物理内存、Swap 与大内存进程",
                        "prompt", "检查本机内存与 Swap 占用",
                        "triggerType", "QUICK_CHECK"
                ),
                Map.of(
                        "id", "disk-space-check",
                        "label", "检查磁盘空间",
                        "badge", "磁盘",
                        "description", "检查主分区使用率与剩余空间",
                        "prompt", "检查本机磁盘剩余空间",
                        "triggerType", "QUICK_CHECK"
                ),
                Map.of(
                        "id", "local-files-list",
                        "label", "浏览本地文件",
                        "badge", "文件",
                        "description", "列出当前工作区目录内的文件与文件夹",
                        "prompt", "列出当前项目目录有哪些文件",
                        "triggerType", "QUICK_CHECK"
                )
        );
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamChat(@RequestBody AgentChatRequest request) {
        return orchestratorService.streamInspection(request);
    }

    @GetMapping("/sessions")
    public List<Map<String, Object>> listSessions() {
        List<ChatMessage> recent = chatMessageRepository.findTop200ByOrderByCreatedAtDesc();
        Map<String, List<ChatMessage>> grouped = new java.util.LinkedHashMap<>();
        for (ChatMessage m : recent) {
            grouped.computeIfAbsent(m.getSessionId(), k -> new java.util.ArrayList<>()).add(m);
        }
        List<Map<String, Object>> sessions = new java.util.ArrayList<>();
        for (Map.Entry<String, List<ChatMessage>> entry : grouped.entrySet()) {
            List<ChatMessage> msgs = entry.getValue();
            ChatMessage latest = msgs.get(0);
            String title = msgs.stream()
                    .filter(m -> "user".equals(m.getRole()))
                    .reduce((first, second) -> second) // earliest user prompt in this session
                    .map(ChatMessage::getContent)
                    .orElse("本机巡检会话");
            if (title.length() > 28) title = title.substring(0, 28) + "…";
            Long latestReportId = msgs.stream()
                    .map(ChatMessage::getReportId)
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElse(null);

            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("sessionId", entry.getKey());
            item.put("title", title);
            item.put("updatedAt", latest.getCreatedAt());
            item.put("messageCount", msgs.size());
            item.put("latestReportId", latestReportId);
            sessions.add(item);
        }
        return sessions;
    }

    @GetMapping("/history")
    public List<ChatMessage> getHistory(@RequestParam(defaultValue = "default-session") String sessionId) {
        return chatMessageRepository.findBySessionIdOrderByCreatedAtAsc(sessionId);
    }

    @DeleteMapping("/history")
    @Transactional
    public Map<String, Object> clearHistory(@RequestParam(defaultValue = "default-session") String sessionId) {
        chatMessageRepository.deleteBySessionId(sessionId);
        return Map.of("cleared", true, "sessionId", sessionId);
    }
}
