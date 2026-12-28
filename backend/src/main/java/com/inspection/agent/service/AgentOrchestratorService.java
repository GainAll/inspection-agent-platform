package com.inspection.agent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.agent.dto.AgentChatRequest;
import com.inspection.agent.dto.AgentStepEvent;
import com.inspection.agent.dto.SkillExecutionResult;
import com.inspection.agent.entity.ChatMessage;
import com.inspection.agent.entity.InspectionReport;
import com.inspection.agent.entity.LlmModel;
import com.inspection.agent.entity.SkillDefinition;
import com.inspection.agent.repository.ChatMessageRepository;
import com.inspection.agent.repository.LlmModelRepository;
import com.inspection.agent.repository.SkillDefinitionRepository;
import com.inspection.agent.skill.SkillExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Intelligent 3-mode Agent Orchestrator with True Bounded Multi-Step ReAct Loop,
 * Harness Observability Auditing, Log Compression, and Lightweight SOP RAG:
 * - CHAT: open free chat, greetings, general Q&A, ops/report follow-up
 * - QUERY_SKILL: bounded multi-step Plan + ReAct loop (up to MAX_REACT_STEPS=4) across host metrics,
 *   local files, Drain-style log anomaly analysis, HTTP service probing, and SOP RAG
 * - REPORT: full host inspection -> persists standardized server report
 */
@Service
public class AgentOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(AgentOrchestratorService.class);
    public static final int MAX_REACT_STEPS = 4;

    public enum RouteMode { CHAT, QUERY_SKILL, REPORT }

    public record RouteDecision(
            RouteMode mode,
            List<String> skillKeys,
            String think,
            Map<String, Map<String, Object>> skillArgs
    ) {
        public RouteDecision(RouteMode mode, List<String> skillKeys, String think) {
            this(mode, skillKeys, think, Map.of());
        }
    }

    public record ReActNextDecision(
            boolean done,
            String nextSkill,
            Map<String, Object> args,
            String thought
    ) {}

    private static final Pattern EXPLICIT_PATH_PATTERN = Pattern.compile(
            "(~/[\\w./\\-\\u4e00-\\u9fa5]+|/[\\w./\\-\\u4e00-\\u9fa5]+|[\\w./\\-\\u4e00-\\u9fa5]+\\.(?:sh|py|java|ts|tsx|js|vue|json|yml|yaml|xml|sql|md|txt|log|html|css|properties|conf|csv|env))"
    );
    private static final Pattern HTTP_URL_PATTERN = Pattern.compile("(https?://[\\w.:/\\-?=&%]+)");
    private static final Pattern QUOTED_TEXT_PATTERN = Pattern.compile(
            "[「『\"'“‘]([^」』\"'”’]{1,80})[」』\"'”’]"
    );

    private final SkillDefinitionRepository skillRepository;
    private final LlmModelRepository modelRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final SkillExecutorService skillExecutor;
    private final ReportSynthesizerService reportSynthesizer;
    private final InspectionReportService reportService;
    private final LlmClientService llmClientService;
    private final HarnessAuditService auditService;
    private final SopKnowledgeBaseService sopKnowledgeBaseService;
    private final Executor agentIoExecutor;
    private final ObjectMapper objectMapper;

    @Autowired
    public AgentOrchestratorService(
            SkillDefinitionRepository skillRepository,
            LlmModelRepository modelRepository,
            ChatMessageRepository chatMessageRepository,
            SkillExecutorService skillExecutor,
            ReportSynthesizerService reportSynthesizer,
            InspectionReportService reportService,
            LlmClientService llmClientService,
            HarnessAuditService auditService,
            SopKnowledgeBaseService sopKnowledgeBaseService,
            @Qualifier("agentIoExecutor") Executor agentIoExecutor,
            ObjectMapper objectMapper
    ) {
        this.skillRepository = skillRepository;
        this.modelRepository = modelRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.skillExecutor = skillExecutor;
        this.reportSynthesizer = reportSynthesizer;
        this.reportService = reportService;
        this.llmClientService = llmClientService;
        this.auditService = auditService;
        this.sopKnowledgeBaseService = sopKnowledgeBaseService;
        this.agentIoExecutor = agentIoExecutor != null ? agentIoExecutor : ForkJoinPool.commonPool();
        this.objectMapper = objectMapper;
    }

    /** Convenience constructor for unit tests without Spring context. */
    public AgentOrchestratorService(
            SkillDefinitionRepository skillRepository,
            LlmModelRepository modelRepository,
            ChatMessageRepository chatMessageRepository,
            SkillExecutorService skillExecutor,
            ReportSynthesizerService reportSynthesizer,
            InspectionReportService reportService,
            LlmClientService llmClientService,
            ObjectMapper objectMapper
    ) {
        this(skillRepository, modelRepository, chatMessageRepository, skillExecutor, reportSynthesizer,
                reportService, llmClientService, null, new SopKnowledgeBaseService(),
                ForkJoinPool.commonPool(), objectMapper);
    }

    public SseEmitter streamInspection(AgentChatRequest request) {
        SseEmitter emitter = new SseEmitter(120_000L);
        emitter.onTimeout(() -> log.warn("SSE stream timed out for session={}", request.getSessionId()));
        emitter.onError(ex -> log.warn("SSE stream error for session={}: {}", request.getSessionId(), ex.getMessage()));

        String sessionId = (request.getSessionId() != null && !request.getSessionId().isBlank())
                ? request.getSessionId()
                : "default-session";
        String userPrompt = (request.getMessage() != null && !request.getMessage().isBlank())
                ? request.getMessage().trim()
                : "你好";

        List<ChatMessage> history = chatMessageRepository.findBySessionIdOrderByCreatedAtAsc(sessionId);

        ChatMessage userMsg = new ChatMessage();
        userMsg.setSessionId(sessionId);
        userMsg.setRole("user");
        userMsg.setContent(userPrompt);
        chatMessageRepository.save(userMsg);

        String requestId = "req-" + UUID.randomUUID().toString().substring(0, 8);
        CompletableFuture.runAsync(
                () -> runPipeline(emitter, requestId, sessionId, userPrompt, request, history),
                agentIoExecutor
        );
        return emitter;
    }

    /**
     * Synchronous full host inspection entry point used by dynamic Cron ScheduledTaskService.
     */
    public InspectionReport runScheduledFullInspection(Long modelId, String taskName) {
        long startAll = System.currentTimeMillis();
        String requestId = "cron-" + UUID.randomUUID().toString().substring(0, 8);
        String sessionId = "scheduled-" + requestId;
        LlmModel model = resolveModel(modelId);
        List<SkillDefinition> enabledSkills = skillRepository.findByEnabledTrueOrderBySortOrderAscIdAsc();
        List<SkillDefinition> planned = defaultFullSkills(enabledSkills);

        List<SkillExecutionResult> results = new ArrayList<>();
        List<AgentStepEvent> steps = new ArrayList<>();
        int idx = 1;
        for (SkillDefinition skill : planned) {
            String cmd = buildSkillCommand(skill, Map.of());
            SkillExecutionResult execResult = skillExecutor.execute(skill, Map.of());
            if (auditService != null) {
                auditService.recordToolExecution(requestId, sessionId, skill, cmd, Map.of(), execResult);
            }
            results.add(execResult);
            String st = (execResult.isSuccess() && "HEALTHY".equals(execResult.getLevel())) ? "success" : "error";
            AgentStepEvent ev = AgentStepEvent.of("cron-step-" + idx++, "SKILL_DONE", skill.getName(), st, execResult.getPlainSummary());
            ev.setSkillKey(skill.getSkillKey());
            ev.setSkillName(skill.getName());
            ev.setCommand(cmd);
            ev.setDurationMs(execResult.getDurationMs());
            steps.add(ev);
        }

        InspectionReport report = reportSynthesizer.synthesize(
                "定时巡检：" + taskName, "SCHEDULED", model, results, steps, System.currentTimeMillis() - startAll
        );
        return reportService.save(report);
    }

    private void runPipeline(
            SseEmitter emitter,
            String requestId,
            String sessionId,
            String userPrompt,
            AgentChatRequest request,
            List<ChatMessage> history
    ) {
        long startAll = System.currentTimeMillis();
        List<AgentStepEvent> recordedSteps = new ArrayList<>();
        boolean baselineMode = "BASELINE".equalsIgnoreCase(request.getEvalMode());

        try {
            LlmModel model = resolveModel(request.getModelId());
            LlmModel chatModel = resolvePreferredChatModel(model);
            String modelLabel = model != null ? model.getName().replaceAll("（.*?）", "").trim() : "内置巡检引擎";
            String chatModelLabel = chatModel != null ? chatModel.getName().replaceAll("（.*?）", "").trim() : modelLabel;
            List<SkillDefinition> enabledSkills = skillRepository.findByEnabledTrueOrderBySortOrderAscIdAsc();

            // 1. Intent Routing (CHAT / QUERY_SKILL / REPORT)
            RouteDecision decision = decideRoute(userPrompt, request, chatModel, enabledSkills, requestId, sessionId, baselineMode);
            sendEvent(emitter, "route", Map.of(
                    "mode", decision.mode().name(),
                    "modelName", decision.mode() == RouteMode.CHAT ? chatModelLabel : modelLabel,
                    "requestId", requestId
            ));

            // 2A. Open Free Chat & Ops Q&A Mode
            if (decision.mode() == RouteMode.CHAT) {
                String answer = generateChatReply(chatModel, userPrompt, history, requestId, sessionId);
                ChatMessage assistantMsg = new ChatMessage();
                assistantMsg.setSessionId(sessionId);
                assistantMsg.setRole("assistant");
                assistantMsg.setContent(answer);
                assistantMsg.setModelUsed(chatModelLabel);
                chatMessageRepository.save(assistantMsg);

                sendEvent(emitter, "reply", Map.of(
                        "mode", "CHAT",
                        "content", answer,
                        "modelUsed", chatModelLabel,
                        "requestId", requestId,
                        "messageId", assistantMsg.getId()
                ));
                sendEvent(emitter, "done", Map.of("mode", "CHAT", "requestId", requestId, "durationMs", System.currentTimeMillis() - startAll));
                emitter.complete();
                return;
            }

            // 2B. Skill Execution Modes (QUERY_SKILL or REPORT)
            if (enabledSkills.isEmpty()) {
                throw new IllegalStateException("当前没有已启用的巡检技能，请先在「技能管理」中开启至少一项。");
            }

            Map<String, SkillDefinition> byKey = enabledSkills.stream()
                    .collect(Collectors.toMap(SkillDefinition::getSkillKey, s -> s, (a, b) -> a, LinkedHashMap::new));

            List<SkillDefinition> plannedSkills = decision.skillKeys().stream()
                    .map(byKey::get)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());

            if (plannedSkills.isEmpty()) {
                plannedSkills = defaultFullSkills(enabledSkills);
            }

            String skillMode = (request.getForceSkills() != null && !request.getForceSkills().isEmpty())
                    ? plannedSkills.stream().map(SkillDefinition::getName).collect(Collectors.joining("、"))
                    : (baselineMode ? "Baseline单步" : "Plan+ReAct");

            AgentStepEvent planEvent = AgentStepEvent.of(
                    "step-plan",
                    "PLAN",
                    "制定执行计划",
                    "success",
                    "初始计划执行 " + plannedSkills.size() + " 项技能"
            );
            planEvent.setCommand("aibot plan --mode " + decision.mode().name().toLowerCase(Locale.ROOT)
                    + " --skills " + plannedSkills.stream().map(SkillDefinition::getSkillKey).collect(Collectors.joining(",")));
            planEvent.setDurationMs(System.currentTimeMillis() - startAll);
            Map<String, Object> planDetail = new LinkedHashMap<>();
            planDetail.put("plannedSkills", plannedSkills.stream().map(SkillDefinition::getSkillKey).toList());
            planDetail.put("modelName", modelLabel);
            planDetail.put("skillMode", skillMode);
            planDetail.put("think", decision.think());
            planDetail.put("requestId", requestId);
            if (decision.skillArgs() != null && !decision.skillArgs().isEmpty()) {
                planDetail.put("skillArgs", decision.skillArgs());
            }
            planEvent.setDetail(planDetail);
            recordedSteps.add(planEvent);
            sendEvent(emitter, "step", planEvent);

            // Execute planned skills + True Bounded Multi-Step ReAct loop
            List<SkillExecutionResult> results = new ArrayList<>();
            Set<String> executedSignatures = new HashSet<>();
            Deque<SkillCall> queue = new ArrayDeque<>();
            for (SkillDefinition sk : plannedSkills) {
                Map<String, Object> args = resolveRuntimeArgsForSkill(sk, userPrompt, decision.skillArgs());
                queue.add(new SkillCall(sk, args, "初始计划"));
            }

            int stepCounter = 0;
            int maxStepsAllowed = decision.mode() == RouteMode.REPORT ? Math.max(plannedSkills.size() + 1, 8)
                    : (baselineMode ? plannedSkills.size() : MAX_REACT_STEPS);

            while (!queue.isEmpty() && stepCounter < maxStepsAllowed) {
                SkillCall call = queue.poll();
                SkillDefinition skill = call.skill();
                String sig = buildExecutionDedupKey(skill.getSkillKey(), call.args());
                if (!executedSignatures.add(sig)) continue;

                stepCounter++;
                String stepId = "step-skill-" + stepCounter;
                String cmdStr = buildSkillCommand(skill, call.args());

                AgentStepEvent startEv = AgentStepEvent.of(stepId, "SKILL_START", skill.getName(), "running", "执行中...");
                startEv.setSkillKey(skill.getSkillKey());
                startEv.setSkillName(skill.getName());
                startEv.setCommand(cmdStr);
                sendEvent(emitter, "step", startEv);

                SkillExecutionResult execResult = skillExecutor.execute(skill, call.args());
                if (auditService != null) {
                    auditService.recordToolExecution(requestId, sessionId, skill, cmdStr, call.args(), execResult);
                }
                results.add(execResult);

                String status = (execResult.isSuccess() && "HEALTHY".equals(execResult.getLevel())) ? "success" : "error";
                AgentStepEvent doneEv = AgentStepEvent.of(stepId, "SKILL_DONE", skill.getName(), status, execResult.getPlainSummary());
                doneEv.setSkillKey(skill.getSkillKey());
                doneEv.setSkillName(skill.getName());
                doneEv.setCommand(cmdStr);
                doneEv.setDurationMs(execResult.getDurationMs());
                doneEv.setDetail(Map.of(
                        "level", execResult.getLevel(),
                        "reason", call.reason(),
                        "primaryValue", execResult.getPrimaryValueText() != null ? execResult.getPrimaryValueText() : "-",
                        "rawData", execResult.getRawData() != null ? execResult.getRawData() : Map.of()
                ));
                recordedSteps.add(doneEv);
                sendEvent(emitter, "step", doneEv);

                // Adaptive ReAct Reflection once initial queue empties (ONLY in FULL mode, QUERY_SKILL)
                if (queue.isEmpty()
                        && decision.mode() == RouteMode.QUERY_SKILL
                        && !baselineMode
                        && stepCounter < maxStepsAllowed
                        && shouldTriggerReActReflection(userPrompt, results)) {

                    ReActNextDecision nextDecision = decideNextReActStep(
                            chatModel, userPrompt, results, enabledSkills, executedSignatures, requestId, sessionId
                    );
                    if (nextDecision != null && !nextDecision.done() && nextDecision.nextSkill() != null) {
                        SkillDefinition nextSk = byKey.get(nextDecision.nextSkill());
                        if (nextSk != null) {
                            Map<String, Object> nextArgs = nextDecision.args() != null ? nextDecision.args() : Map.of();
                            String nextSig = buildExecutionDedupKey(nextSk.getSkillKey(), nextArgs);
                            if (!executedSignatures.contains(nextSig)) {
                                AgentStepEvent reflectEv = AgentStepEvent.of(
                                        "step-react-" + stepCounter,
                                        "PLAN",
                                        "ReAct 反思补查",
                                        "success",
                                        nextDecision.thought() + " → 追加调用 " + nextSk.getName()
                                );
                                reflectEv.setCommand("aibot react --next " + nextSk.getSkillKey());
                                reflectEv.setDetail(Map.of("thought", nextDecision.thought(), "nextSkill", nextSk.getSkillKey(), "args", nextArgs));
                                recordedSteps.add(reflectEv);
                                sendEvent(emitter, "step", reflectEv);
                                queue.add(new SkillCall(nextSk, nextArgs, nextDecision.thought()));
                            }
                        }
                    }
                }
            }

            // Grounded SOP RAG Retrieval step in FULL mode whenever anomalies are detected
            List<SopKnowledgeBaseService.SopMatch> ragMatches = List.of();
            if (decision.mode() == RouteMode.QUERY_SKILL && !baselineMode && sopKnowledgeBaseService != null) {
                boolean hasAnomaly = results.stream().anyMatch(r -> !r.isSuccess() || !"HEALTHY".equals(r.getLevel()));
                boolean ragAlreadyRan = results.stream().anyMatch(r -> "sop_knowledge_search".equals(r.getSkillKey()));
                if (hasAnomaly && !ragAlreadyRan) {
                    String ragQuery = buildRagQueryFromResults(userPrompt, results);
                    ragMatches = sopKnowledgeBaseService.retrieve(ragQuery, 2);
                    if (!ragMatches.isEmpty()) {
                        AgentStepEvent ragEv = AgentStepEvent.of(
                                "step-rag",
                                "SKILL_DONE",
                                "排障 SOP 知识库检索（RAG）",
                                "success",
                                "匹配 " + ragMatches.size() + " 篇 SOP：" + ragMatches.get(0).entry().title()
                        );
                        ragEv.setSkillKey("sop_knowledge_search");
                        ragEv.setCommand("rag.sop --topK 2");
                        ragEv.setDetail(Map.of("matches", ragMatches.stream().map(m -> Map.of(
                                "id", m.entry().id(), "title", m.entry().title(), "score", m.score()
                        )).toList()));
                        recordedSteps.add(ragEv);
                        sendEvent(emitter, "step", ragEv);
                    }
                }
            }

            // 3A. Targeted Q&A / Multi-Step Diagnosis / File & Log Mode (QUERY_SKILL)
            if (decision.mode() == RouteMode.QUERY_SKILL) {
                String conciseReply = synthesizeTargetedAnswer(chatModel, userPrompt, results, ragMatches, requestId, sessionId, baselineMode);
                ChatMessage assistantMsg = new ChatMessage();
                assistantMsg.setSessionId(sessionId);
                assistantMsg.setRole("assistant");
                assistantMsg.setContent(conciseReply);
                assistantMsg.setStepsJson(objectMapper.writeValueAsString(recordedSteps));
                assistantMsg.setModelUsed(chatModelLabel);
                chatMessageRepository.save(assistantMsg);

                sendEvent(emitter, "reply", Map.of(
                        "mode", "QUERY_SKILL",
                        "content", conciseReply,
                        "modelUsed", chatModelLabel,
                        "requestId", requestId,
                        "steps", recordedSteps,
                        "messageId", assistantMsg.getId()
                ));
                sendEvent(emitter, "done", Map.of("mode", "QUERY_SKILL", "requestId", requestId, "durationMs", System.currentTimeMillis() - startAll));
                emitter.complete();
                return;
            }

            // 3B. Full Report Mode (REPORT)
            AgentStepEvent synthStart = AgentStepEvent.of(
                    "step-synth", "SYNTHESIS_START", "生成服务器巡检报告", "running", "正在整理服务器指标与结论..."
            );
            synthStart.setCommand("report.synthesize --type server-metrics --persist mysql");
            sendEvent(emitter, "step", synthStart);

            long synthBegin = System.currentTimeMillis();
            InspectionReport report = reportSynthesizer.synthesize(
                    userPrompt,
                    request.getTriggerType(),
                    model,
                    results,
                    recordedSteps,
                    System.currentTimeMillis() - startAll
            );
            report = reportService.save(report);

            AgentStepEvent synthDone = AgentStepEvent.of(
                    "step-synth",
                    "SYNTHESIS_DONE",
                    "生成服务器巡检报告",
                    "success",
                    report.getTldrSummary()
            );
            synthDone.setCommand("report.save --id " + report.getId());
            synthDone.setDurationMs(System.currentTimeMillis() - synthBegin);
            recordedSteps.add(synthDone);
            sendEvent(emitter, "step", synthDone);

            ChatMessage assistantMsg = new ChatMessage();
            assistantMsg.setSessionId(sessionId);
            assistantMsg.setRole("assistant");
            assistantMsg.setContent(report.getTldrSummary());
            assistantMsg.setStepsJson(objectMapper.writeValueAsString(recordedSteps));
            assistantMsg.setReportId(report.getId());
            assistantMsg.setModelUsed(report.getModelUsed());
            chatMessageRepository.save(assistantMsg);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("report", report);
            payload.put("messageId", assistantMsg.getId());
            payload.put("requestId", requestId);
            payload.put("steps", recordedSteps);
            sendEvent(emitter, "report", payload);
            sendEvent(emitter, "done", Map.of("mode", "REPORT", "reportId", report.getId(), "requestId", requestId, "durationMs", System.currentTimeMillis() - startAll));
            emitter.complete();
        } catch (Exception e) {
            log.error("Agent pipeline failed [requestId={}]: {}", requestId, e.getMessage(), e);
            AgentStepEvent errEv = AgentStepEvent.of("step-error", "ERROR", "执行中断", "error", e.getMessage());
            sendEvent(emitter, "step", errEv);
            sendEvent(emitter, "error", Map.of("message", e.getMessage() != null ? e.getMessage() : "未知错误"));
            emitter.complete();
        }
    }

    private record SkillCall(SkillDefinition skill, Map<String, Object> args, String reason) {}

    private boolean shouldTriggerReActReflection(String userPrompt, List<SkillExecutionResult> results) {
        if (results.isEmpty()) return false;
        boolean hasAnomalyOrError = results.stream().anyMatch(r -> !r.isSuccess() || !"HEALTHY".equals(r.getLevel()));
        String p = userPrompt == null ? "" : userPrompt.toLowerCase(Locale.ROOT);
        boolean isInvestigation = p.contains("排查") || p.contains("根因") || p.contains("定位")
                || p.contains("为什么") || p.contains("故障") || p.contains("502") || p.contains("503")
                || p.contains("报错") || p.contains("卡顿") || p.contains("异常");
        return hasAnomalyOrError || isInvestigation;
    }

    /**
     * True Observation-driven ReAct reflection step: feeds prior Observations back to LLM
     * and asks whether root cause is clear or one more follow-up skill is needed.
     */
    private ReActNextDecision decideNextReActStep(
            LlmModel model,
            String userPrompt,
            List<SkillExecutionResult> results,
            List<SkillDefinition> enabledSkills,
            Set<String> executedSignatures,
            String requestId,
            String sessionId
    ) {
        // Deterministic fast follow-up when real LLM isn't available
        if (!llmClientService.isRealLlmUsable(model)) {
            return deterministicReActFollowUp(userPrompt, results, enabledSkills, executedSignatures);
        }

        try {
            String obsText = formatResultsDigest(results, 1800);
            String remainingCatalog = enabledSkills.stream()
                    .filter(s -> !"local_file_write".equals(s.getSkillKey()))
                    .map(s -> "- " + s.getSkillKey() + ": " + s.getName())
                    .collect(Collectors.joining("\n"));

            String sys = """
                    你是智能巡检 Agent 的 ReAct 反思器。请根据用户问题和目前已采集的真实 Observation，判断是否还需要补充调用 1 个技能来定位根因：
                    - 如果现有证据已足以精准回答用户问题或定位故障根因，输出：{"done":true,"thought":"证据充分"}
                    - 如果发现了异常（如 CPU/内存偏高但未查高占用进程、HTTP 探活 502/超时但未分析关联日志、或需要检索排障 SOP），请只选择 1 个最关键的补充技能，输出严格 JSON：
                      {"done":false,"nextSkill":"skill_key","args":{},"thought":"不超过25字的推理依据"}
                    - 禁止重复调用已经拿到相同结果的技能；只输出严格 JSON。

                    可选补充技能：
                    """ + remainingCatalog;

            String usr = "用户问题：" + userPrompt + "\n已采集 Observation：\n" + obsText;
            String raw = llmClientService.chatCompletionAudited(model, sys, usr, requestId, sessionId, "REACT_PLAN").content();
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start < 0 || end <= start) return new ReActNextDecision(true, null, Map.of(), "完成");
            JsonNode node = objectMapper.readTree(raw.substring(start, end + 1));
            boolean done = node.path("done").asBoolean(true);
            if (done) {
                return new ReActNextDecision(true, null, Map.of(), node.path("thought").asText("证据充分"));
            }
            String nextSkill = node.path("nextSkill").asText("").trim();
            Map<String, Object> nextArgs = new LinkedHashMap<>();
            if (node.has("args") && node.get("args").isObject()) {
                nextArgs = objectMapper.convertValue(node.get("args"), new TypeReference<>() {});
            }
            if (nextSkill.isEmpty()) {
                return new ReActNextDecision(true, null, Map.of(), "无须继续");
            }
            return new ReActNextDecision(false, nextSkill, nextArgs, node.path("thought").asText("根据异常结果补充取证"));
        } catch (Exception e) {
            log.warn("ReAct reflection fallback [requestId={}]: {}", requestId, e.getMessage());
            return deterministicReActFollowUp(userPrompt, results, enabledSkills, executedSignatures);
        }
    }

    private ReActNextDecision deterministicReActFollowUp(
            String userPrompt,
            List<SkillExecutionResult> results,
            List<SkillDefinition> enabledSkills,
            Set<String> executedSignatures
    ) {
        Set<String> executedKeys = results.stream().map(SkillExecutionResult::getSkillKey).collect(Collectors.toSet());
        Set<String> available = enabledSkills.stream().map(SkillDefinition::getSkillKey).collect(Collectors.toSet());

        boolean cpuOrMemAbnormal = results.stream()
                .anyMatch(r -> ("host_cpu_inspect".equals(r.getSkillKey()) || "host_memory_inspect".equals(r.getSkillKey()))
                        && !"HEALTHY".equals(r.getLevel()));
        if (cpuOrMemAbnormal && !executedKeys.contains("host_process_top") && available.contains("host_process_top")) {
            return new ReActNextDecision(false, "host_process_top", Map.of(), "检测到资源超阈值，补查 Top 高占用进程定位元凶");
        }
        boolean httpFailed = results.stream()
                .anyMatch(r -> "local_http_probe".equals(r.getSkillKey()) && (!r.isSuccess() || !"HEALTHY".equals(r.getLevel())));
        if (httpFailed && !executedKeys.contains("local_log_inspect") && available.contains("local_log_inspect")) {
            String logPath = extractPathFromPrompt(userPrompt, userPrompt.toLowerCase(Locale.ROOT));
            if (logPath != null && logPath.endsWith(".log")) {
                return new ReActNextDecision(false, "local_log_inspect", Map.of("path", logPath), "服务探活失败，补查关联日志定位错误根因");
            }
        }
        return new ReActNextDecision(true, null, Map.of(), "证据充分");
    }

    public RouteDecision classifyIntentForTest(String prompt, List<SkillDefinition> enabled) {
        List<SkillDefinition> safeSkills = enabled != null ? enabled : List.of();
        String raw = prompt == null ? "" : prompt.trim();
        if (raw.isEmpty()) {
            return new RouteDecision(RouteMode.CHAT, List.of(), "自由对话回复。");
        }
        return heuristicRoute(raw, safeSkills, false);
    }

    private RouteDecision decideRoute(
            String prompt,
            AgentChatRequest request,
            LlmModel model,
            List<SkillDefinition> enabledSkills,
            String requestId,
            String sessionId,
            boolean baselineMode
    ) {
        if ("ONE_CLICK".equalsIgnoreCase(request.getTriggerType())) {
            List<String> keys = defaultFullSkills(enabledSkills).stream().map(SkillDefinition::getSkillKey).toList();
            return new RouteDecision(RouteMode.REPORT, keys, "按顺序检查本机服务器指标，汇总生成标准 PDF 巡检报告。");
        }

        if (request.getForceSkills() != null && !request.getForceSkills().isEmpty()) {
            boolean wantsReport = prompt.contains("报告") || prompt.contains("PDF") || prompt.contains("pdf");
            Map<String, Map<String, Object>> extractedArgs = extractHeuristicArgs(prompt, request.getForceSkills());
            return new RouteDecision(
                    wantsReport ? RouteMode.REPORT : RouteMode.QUERY_SKILL,
                    request.getForceSkills(),
                    "使用指定技能执行本机操作并整理结果。",
                    extractedArgs
            );
        }

        String raw = prompt == null ? "" : prompt.trim();
        if (raw.isEmpty()) {
            return new RouteDecision(RouteMode.CHAT, List.of(), "自由对话回复。");
        }

        RouteDecision heuristic = heuristicRoute(raw, enabledSkills, baselineMode);
        if (llmClientService.isRealLlmUsable(model)) {
            RouteDecision llmDecision = tryLlmRoute(raw, model, enabledSkills, heuristic, requestId, sessionId, baselineMode);
            if (llmDecision != null) {
                return llmDecision;
            }
        }
        return heuristic;
    }

    private RouteDecision tryLlmRoute(
            String prompt,
            LlmModel model,
            List<SkillDefinition> enabledSkills,
            RouteDecision heuristicFallback,
            String requestId,
            String sessionId,
            boolean baselineMode
    ) {
        try {
            String skillCatalog = enabledSkills.stream()
                    .filter(s -> !baselineMode || (!"local_log_inspect".equals(s.getSkillKey()) && !"sop_knowledge_search".equals(s.getSkillKey())))
                    .map(s -> "- " + s.getSkillKey() + ": " + s.getName() + "（" + s.getDescription() + "）")
                    .collect(Collectors.joining("\n"));

            String sys = """
                    你是本机智能助手与巡检 Agent 的意图路由器（3 分类器）。请判断用户这句话属于哪类模式，只输出严格 JSON，不要输出任何额外文字：
                    1. "CHAT"：自由闲聊、打招呼（如你好、讲笑话、写诗、天气、日常聊天）、通用知识/编程/运维概念问答，或针对历史巡检结果的追问（不需要调用实时系统或文件技能）。
                    2. "QUERY_SKILL"：用户想查询本机实时指标（CPU/内存/磁盘/进程/网络）、探测本机 HTTP 服务端口、分析本地日志异常、检索排障 SOP，或者访问/操作本地文件（列目录/读文件/搜文件/写文件）。
                    3. "REPORT"：用户明确要求全面巡检本机、本机体检，或者明确要求生成巡检报告/PDF。

                    可用本机技能列表：
                    """ + skillCatalog + """

                    参数填写规范（放入 args 对应技能下）：
                    - local_file_list: {"path":"目录路径，如 .、~/Desktop"}
                    - local_file_read: {"path":"文件路径","startLine":1,"maxLines":120}
                    - local_file_search: {"directory":"搜索目录","pattern":"*","keyword":"关键词"}
                    - local_file_write: {"path":"目标文件路径","content":"写入内容","append":false}
                    - local_log_inspect: {"path":"日志文件路径","maxLines":3000,"keyword":""}
                    - local_http_probe: {"url":"http://127.0.0.1:端口/路径"}
                    - sop_knowledge_search: {"query":"异常现象关键词","topK":2}

                    输出格式（严格 JSON）：
                    {"mode":"CHAT|QUERY_SKILL|REPORT","skills":["skill_key"],"args":{"skill_key":{}},"think":"不超过30字的简短中文计划"}
                    """;

            String raw = llmClientService.chatCompletionAudited(model, sys, prompt, requestId, sessionId, "ROUTE").content();
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start < 0 || end <= start) return null;
            JsonNode node = objectMapper.readTree(raw.substring(start, end + 1));

            String modeStr = node.path("mode").asText("CHAT").toUpperCase(Locale.ROOT);
            RouteMode mode = switch (modeStr) {
                case "REPORT" -> RouteMode.REPORT;
                case "QUERY_SKILL" -> RouteMode.QUERY_SKILL;
                default -> RouteMode.CHAT;
            };

            Set<String> available = enabledSkills.stream().map(SkillDefinition::getSkillKey).collect(Collectors.toSet());
            List<String> keys = new ArrayList<>();
            if (node.has("skills") && node.get("skills").isArray()) {
                for (JsonNode k : node.get("skills")) {
                    String key = k.asText();
                    if (available.contains(key) && !keys.contains(key)) {
                        if (baselineMode && ("local_log_inspect".equals(key) || "sop_knowledge_search".equals(key))) {
                            continue;
                        }
                        keys.add(key);
                    }
                }
            }

            Map<String, Map<String, Object>> skillArgs = new LinkedHashMap<>();
            if (node.has("args") && node.get("args").isObject()) {
                Iterator<Map.Entry<String, JsonNode>> fields = node.get("args").fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    if (entry.getValue().isObject()) {
                        Map<String, Object> argMap = objectMapper.convertValue(entry.getValue(), new TypeReference<>() {});
                        skillArgs.put(entry.getKey(), argMap);
                    }
                }
            }

            if (mode == RouteMode.CHAT) {
                if (heuristicFallback != null
                        && heuristicFallback.mode() == RouteMode.QUERY_SKILL
                        && heuristicFallback.skillKeys().stream().anyMatch(k ->
                        k.startsWith("local_file_") || "local_log_inspect".equals(k) || "local_http_probe".equals(k))) {
                    return heuristicFallback;
                }
                keys = List.of();
                skillArgs = Map.of();
            } else if (mode == RouteMode.REPORT && keys.isEmpty()) {
                keys = defaultFullSkills(enabledSkills).stream().map(SkillDefinition::getSkillKey).toList();
            } else if (mode == RouteMode.QUERY_SKILL && keys.isEmpty()) {
                return heuristicFallback;
            }

            String think = node.path("think").asText("按需执行本机技能并整理结果。");
            return new RouteDecision(mode, keys, think, skillArgs);
        } catch (Exception e) {
            log.warn("LLM route fallback to heuristic [requestId={}]: {}", requestId, e.getMessage());
            return null;
        }
    }

    private RouteDecision heuristicRoute(String rawPrompt, List<SkillDefinition> enabledSkills, boolean baselineMode) {
        if (rawPrompt == null || rawPrompt.isBlank()) {
            return new RouteDecision(RouteMode.CHAT, List.of(), "自由对话回复。");
        }
        String p = rawPrompt.trim().toLowerCase(Locale.ROOT);
        Set<String> available = enabledSkills.stream().map(SkillDefinition::getSkillKey).collect(Collectors.toSet());

        // 1. Local HTTP probe + optional log analysis (composite fault scenario)
        Matcher urlMatcher = HTTP_URL_PATTERN.matcher(rawPrompt);
        if (urlMatcher.find() && available.contains("local_http_probe")) {
            List<String> keys = new ArrayList<>();
            keys.add("local_http_probe");
            String filePath = extractPathFromPrompt(rawPrompt, p);
            if (!baselineMode && filePath != null && filePath.endsWith(".log") && available.contains("local_log_inspect")) {
                keys.add("local_log_inspect");
            }
            return new RouteDecision(RouteMode.QUERY_SKILL, keys, "探测本机 HTTP 服务并结合日志排查异常。", extractHeuristicArgs(rawPrompt, keys));
        }

        // 2. Log anomaly inspection (.log file or explicit log analysis)
        String extractedPath = extractPathFromPrompt(rawPrompt, p);
        boolean isLogAnalysis = (extractedPath != null && extractedPath.toLowerCase(Locale.ROOT).endsWith(".log"))
                || (p.contains("日志") && (p.contains("分析") || p.contains("排查") || p.contains("扫描") || p.contains("异常") || p.contains("报错")));
        if (isLogAnalysis) {
            if (!baselineMode && available.contains("local_log_inspect")) {
                List<String> keys = List.of("local_log_inspect");
                return new RouteDecision(RouteMode.QUERY_SKILL, keys, "对本地日志执行模板聚类与异常提取。", extractHeuristicArgs(rawPrompt, keys));
            } else if (available.contains("local_file_read")) {
                List<String> keys = List.of("local_file_read");
                return new RouteDecision(RouteMode.QUERY_SKILL, keys, "读取本地日志文件进行分析。", extractHeuristicArgs(rawPrompt, keys));
            }
        }

        // 3. Explicit local file operations
        RouteDecision fileDecision = detectLocalFileRoute(rawPrompt, p, available);
        if (fileDecision != null) {
            return fileDecision;
        }

        // 4. Report follow-up vs full inspection report
        boolean isReportFollowUp = (p.contains("刚才") || p.contains("上次") || p.contains("最近") || p.contains("这份"))
                && (p.contains("为什么") || p.contains("为啥") || p.contains("怎么") || p.contains("如何")
                || p.contains("解释") || p.contains("异常") || p.contains("告警") || p.contains("不通过"))
                && !p.contains("重新") && !p.contains("再生成") && !p.contains("再巡检");

        boolean wantsReport = !isReportFollowUp && (
                p.contains("报告") || p.contains("pdf") || p.contains("全面巡检")
                        || p.contains("一键") || p.contains("体检")
                        || p.contains("巡检本机") || p.contains("巡检服务器")
                        || p.contains("本机巡检") || p.contains("服务器巡检")
                        || p.equals("巡检") || p.equals("开始巡检")
        );
        if (wantsReport) {
            List<String> keys = defaultFullSkills(enabledSkills).stream().map(SkillDefinition::getSkillKey).toList();
            return new RouteDecision(RouteMode.REPORT, keys, "检查本机全部服务器指标并生成标准巡检报告。");
        }

        // 5. Targeted live host metric queries
        List<String> targeted = new ArrayList<>();
        if (p.contains("cpu") || p.contains("处理器") || p.contains("负载") || p.contains("load") || p.contains("卡顿") || p.contains("风扇")) {
            if (available.contains("host_cpu_inspect")) targeted.add("host_cpu_inspect");
            if ((p.contains("卡顿") || p.contains("风扇") || p.contains("进程")) && available.contains("host_process_top")) {
                targeted.add("host_process_top");
            }
        }
        if (p.contains("内存") || p.contains("memory") || p.contains("ram") || p.contains("swap") || p.contains("oom")) {
            if (available.contains("host_memory_inspect")) targeted.add("host_memory_inspect");
        }
        if (p.contains("磁盘") || p.contains("硬盘") || p.contains("空间") || p.contains("存储") || p.contains("disk") || p.contains("分区")) {
            if (available.contains("host_disk_inspect")) targeted.add("host_disk_inspect");
        }
        if (p.contains("进程") || p.contains("process") || p.contains("top") || p.contains("排行")) {
            if (available.contains("host_process_top")) targeted.add("host_process_top");
        }
        if (p.contains("网络") || p.contains("网卡") || p.contains("流量") || p.contains("丢包") || p.contains("ip")) {
            if (available.contains("host_network_inspect")) targeted.add("host_network_inspect");
        }
        if ((p.contains("运行") && (p.contains("多久") || p.contains("时长")))
                || p.contains("uptime") || p.contains("开机") || p.contains("系统信息") || p.contains("主机信息")) {
            if (available.contains("host_system_overview")) targeted.add("host_system_overview");
        }

        boolean isQa = isReportFollowUp || isConceptualQaIntent(p);

        if (!targeted.isEmpty() && !isQa) {
            return new RouteDecision(
                    RouteMode.QUERY_SKILL,
                    new ArrayList<>(new LinkedHashSet<>(targeted)),
                    "按需采集对应本机实时指标并简明答复。"
            );
        }

        return new RouteDecision(RouteMode.CHAT, List.of(), "自由对话与问答回复。");
    }

    private RouteDecision detectLocalFileRoute(String rawPrompt, String p, Set<String> available) {
        boolean mentionsFileOrDir = p.contains("文件") || p.contains("目录") || p.contains("文件夹")
                || p.contains("桌面") || p.contains("desktop") || p.contains("downloads") || p.contains("下载目录")
                || p.contains("文档目录") || p.contains("工作区") || p.contains("项目目录")
                || EXPLICIT_PATH_PATTERN.matcher(rawPrompt).find();
        if (!mentionsFileOrDir) {
            return null;
        }

        boolean wantsWrite = (p.contains("写入") || p.contains("保存") || p.contains("创建文件") || p.contains("新建文件") || p.contains("追加到"))
                && !p.contains("不要写") && !p.contains("不能写");
        boolean wantsSearch = p.contains("搜索") || p.contains("查找") || p.contains("找一下") || p.contains("搜一下") || p.contains("检索");
        boolean wantsRead = p.contains("读取") || p.contains("读一下") || p.contains("打开") || p.contains("查看内容")
                || p.contains("文件内容") || p.contains("里面写了什么") || p.contains("里写了啥") || p.contains("看看") || p.contains("读");
        boolean wantsList = p.contains("列出") || p.contains("有哪些文件") || p.contains("有什么文件")
                || p.contains("目录") || p.contains("文件夹") || p.contains("文件列表") || p.contains("ls");

        List<String> keys = new ArrayList<>();
        String extractedPath = extractPathFromPrompt(rawPrompt, p);
        boolean looksLikeFile = extractedPath != null && extractedPath.matches(".*\\.[a-zA-Z0-9]{1,10}$");

        if (wantsWrite && available.contains("local_file_write")) {
            keys.add("local_file_write");
        } else if (wantsSearch && available.contains("local_file_search")) {
            keys.add("local_file_search");
        } else {
            if (wantsList && (!looksLikeFile || p.contains("列出") || p.contains("有哪些文件") || p.contains("有什么文件"))
                    && available.contains("local_file_list")) {
                keys.add("local_file_list");
            }
            if ((looksLikeFile || (wantsRead && !wantsList)) && available.contains("local_file_read")) {
                keys.add("local_file_read");
            }
            if (keys.isEmpty() && available.contains("local_file_list")) {
                keys.add("local_file_list");
            }
        }

        if (keys.isEmpty()) {
            return null;
        }

        Map<String, Map<String, Object>> args = extractHeuristicArgs(rawPrompt, keys);
        return new RouteDecision(RouteMode.QUERY_SKILL, keys, "访问本机文件系统并整理执行结果。", args);
    }

    private Map<String, Map<String, Object>> extractHeuristicArgs(String rawPrompt, List<String> skillKeys) {
        Map<String, Map<String, Object>> argsMap = new LinkedHashMap<>();
        String p = rawPrompt == null ? "" : rawPrompt.toLowerCase(Locale.ROOT);
        String extractedPath = extractPathFromPrompt(rawPrompt, p);

        for (String key : skillKeys) {
            if ("local_file_list".equals(key)) {
                Map<String, Object> m = new LinkedHashMap<>();
                String dirPath = extractedPath;
                if (dirPath != null && dirPath.matches(".*\\.[a-zA-Z0-9]{1,10}$")) {
                    int slash = dirPath.lastIndexOf('/');
                    dirPath = slash > 0 ? dirPath.substring(0, slash) : ".";
                }
                m.put("path", dirPath != null ? dirPath : ".");
                if (p.contains("隐藏")) m.put("showHidden", true);
                argsMap.put(key, m);
            } else if ("local_file_read".equals(key)) {
                Map<String, Object> m = new LinkedHashMap<>();
                if (extractedPath != null) m.put("path", extractedPath);
                argsMap.put(key, m);
            } else if ("local_log_inspect".equals(key)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("path", extractedPath != null ? extractedPath : "backend.log");
                String kw = extractSearchKeyword(rawPrompt);
                if (!kw.isBlank()) m.put("keyword", kw);
                argsMap.put(key, m);
            } else if ("local_http_probe".equals(key)) {
                Map<String, Object> m = new LinkedHashMap<>();
                Matcher um = HTTP_URL_PATTERN.matcher(rawPrompt != null ? rawPrompt : "");
                if (um.find()) m.put("url", um.group(1));
                argsMap.put(key, m);
            } else if ("sop_knowledge_search".equals(key)) {
                argsMap.put(key, Map.of("query", rawPrompt != null ? rawPrompt : "", "topK", 2));
            } else if ("local_file_search".equals(key)) {
                Map<String, Object> m = new LinkedHashMap<>();
                String dirPath = extractedPath;
                if (dirPath != null && dirPath.matches(".*\\.[a-zA-Z0-9]{1,10}$")) {
                    m.put("pattern", "*" + dirPath);
                    dirPath = ".";
                }
                m.put("directory", dirPath != null ? dirPath : ".");
                String kw = extractSearchKeyword(rawPrompt);
                if (kw != null && !kw.isBlank()) m.put("keyword", kw);
                argsMap.put(key, m);
            } else if ("local_file_write".equals(key)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("path", extractedPath != null ? extractedPath : "agent-note.md");
                m.put("append", p.contains("追加"));
                String content = extractWriteContent(rawPrompt);
                if (content != null) m.put("content", content);
                argsMap.put(key, m);
            }
        }
        return argsMap;
    }

    private String extractPathFromPrompt(String rawPrompt, String lowerPrompt) {
        if (rawPrompt == null) return null;
        // Strip http(s) URLs first so URL paths aren't mistaken for local paths
        String withoutUrls = HTTP_URL_PATTERN.matcher(rawPrompt).replaceAll(" ");
        Matcher m = EXPLICIT_PATH_PATTERN.matcher(withoutUrls);
        if (m.find()) {
            return m.group(1);
        }
        if (lowerPrompt.contains("桌面") || lowerPrompt.contains("desktop")) return "~/Desktop";
        if (lowerPrompt.contains("下载") || lowerPrompt.contains("downloads")) return "~/Downloads";
        if (lowerPrompt.contains("文档") || lowerPrompt.contains("documents")) return "~/Documents";
        if (lowerPrompt.contains("家目录") || lowerPrompt.contains("用户目录")) return "~";
        if (lowerPrompt.contains("当前目录") || lowerPrompt.contains("工作区") || lowerPrompt.contains("项目目录")) return ".";
        return null;
    }

    private String extractSearchKeyword(String rawPrompt) {
        if (rawPrompt == null) return "";
        Matcher qm = QUOTED_TEXT_PATTERN.matcher(rawPrompt);
        if (qm.find()) {
            return qm.group(1).trim();
        }
        Matcher explicitKw = Pattern.compile("(?:包含|含有|关键词(?:为|是)?)\\s*([\\w.\\-\\u4e00-\\u9fa5]{1,40})").matcher(rawPrompt);
        if (explicitKw.find()) {
            return explicitKw.group(1).replaceAll("(?:的文件|文件|内容)$", "").trim();
        }
        Matcher kw = Pattern.compile("(?:搜一下|搜索|查找|检索)\\s*([\\w.\\-\\u4e00-\\u9fa5]{1,40})").matcher(rawPrompt);
        if (kw.find()) {
            String candidate = kw.group(1).replaceAll("(?:的文件|文件|内容)$", "").trim();
            if (!candidate.isEmpty() && !"本地".equals(candidate) && !"当前目录".equals(candidate)) {
                return candidate;
            }
        }
        return "";
    }

    private String extractWriteContent(String rawPrompt) {
        if (rawPrompt == null) return "";
        Matcher m = Pattern.compile("(?:内容为|内容是|写入内容|写入|保存内容)[:：\\s]*(.+)$", Pattern.DOTALL).matcher(rawPrompt);
        if (m.find()) {
            return m.group(1).trim();
        }
        return rawPrompt;
    }

    private Map<String, Object> resolveRuntimeArgsForSkill(
            SkillDefinition skill,
            String userPrompt,
            Map<String, Map<String, Object>> plannedArgs
    ) {
        Map<String, Object> merged = new LinkedHashMap<>();
        String key = skill.getSkillKey();
        if (key.startsWith("local_file_") || "local_log_inspect".equals(key)
                || "local_http_probe".equals(key) || "sop_knowledge_search".equals(key)) {
            Map<String, Map<String, Object>> heuristicArgs = extractHeuristicArgs(userPrompt, List.of(key));
            if (heuristicArgs.containsKey(key)) {
                merged.putAll(heuristicArgs.get(key));
            }
        }
        if (plannedArgs != null && plannedArgs.containsKey(key)) {
            Map<String, Object> llmArgs = plannedArgs.get(key);
            if (llmArgs != null) {
                for (Map.Entry<String, Object> e : llmArgs.entrySet()) {
                    if (e.getValue() != null && !String.valueOf(e.getValue()).isBlank()) {
                        merged.put(e.getKey(), e.getValue());
                    }
                }
            }
        }
        return merged;
    }

    private boolean isConceptualQaIntent(String p) {
        boolean hasQaCue = p.contains("什么是") || p.contains("什么意思") || p.contains("啥意思")
                || p.contains("为什么") || p.contains("为啥")
                || p.contains("怎么清理") || p.contains("如何清理")
                || p.contains("怎么释放") || p.contains("如何释放")
                || p.contains("怎么优化") || p.contains("如何优化")
                || p.contains("怎么处理") || p.contains("如何处理")
                || p.contains("怎么解决") || p.contains("如何解决")
                || p.contains("怎么排查") || p.contains("如何排查")
                || p.contains("怎么办") || p.contains("含义") || p.contains("原理")
                || p.contains("解释") || p.contains("建议")
                || ((p.contains("刚才") || p.contains("上次")) && (p.contains("告警") || p.contains("不通过") || p.contains("异常")));
        boolean hasLiveCheckVerb = p.contains("看看") || p.contains("查一下") || p.contains("查查")
                || p.contains("查询") || p.contains("检测") || p.contains("测一下")
                || p.contains("多少") || p.contains("还剩") || p.contains("实时")
                || p.contains("当前") || p.contains("现在") || p.contains("高不高")
                || p.contains("哪个进程") || p.contains("最占") || p.contains("最吃")
                || p.contains("排行");
        return hasQaCue && !hasLiveCheckVerb;
    }

    private String generateChatReply(
            LlmModel model,
            String userPrompt,
            List<ChatMessage> history,
            String requestId,
            String sessionId
    ) {
        Optional<InspectionReport> latestReport = reportService.findLatest();
        String latestContext = latestReport.map(r ->
                "最近一次本机巡检（" + r.getCreatedAt() + "，状态：" + r.getHealthLevel()
                        + "，评分：" + r.getHealthScore() + "）：" + r.getTldrSummary()
        ).orElse("目前尚未执行过本机巡检。");

        if (llmClientService.isRealLlmUsable(model)) {
            try {
                List<Map<String, String>> msgs = new ArrayList<>();
                msgs.add(Map.of("role", "system", "content",
                        "你是用户的本地智能助手与本机巡检专家（AI-Bot）。"
                                + "你可以与用户自由闲聊、回答通用知识/编程/技术问题，也可以结合本机状态协助运维排障和访问本地文件。\n"
                                + "最近巡检背景（仅在用户问到巡检或本机状态时参考）：" + latestContext + "\n"
                                + "要求：自然友好、简洁清晰、直接回答用户问题，不要拒绝正常闲聊。"));
                int startIdx = Math.max(0, history.size() - 10);
                for (int i = startIdx; i < history.size(); i++) {
                    ChatMessage h = history.get(i);
                    msgs.add(Map.of("role", "user".equals(h.getRole()) ? "user" : "assistant", "content", h.getContent()));
                }
                msgs.add(Map.of("role", "user", "content", userPrompt));
                return llmClientService.chatMessagesAudited(model, msgs, requestId, sessionId, "CHAT").content();
            } catch (Exception e) {
                log.warn("CHAT LLM failed [requestId={}]: {}", requestId, e.getMessage());
            }
        }

        String p = userPrompt.toLowerCase(Locale.ROOT);
        if (p.contains("swap") || p.contains("交换空间")) {
            return "Swap（交换空间）是磁盘上划出的一块虚拟内存区域：当物理内存紧张时，系统会把不活跃的内存页换出到磁盘，避免直接触发 OOM，但频繁换入换出会拖慢响应。";
        }
        return "你好！当前自由对话已开启，但本地大模型暂未连通。请检查 Ollama 状态后即可自由闲聊；现在也可以直接让我查看 CPU/内存/磁盘或读写本地文件。";
    }

    private String synthesizeTargetedAnswer(
            LlmModel model,
            String userPrompt,
            List<SkillExecutionResult> results,
            List<SopKnowledgeBaseService.SopMatch> ragMatches,
            String requestId,
            String sessionId,
            boolean baselineMode
    ) {
        String digest = formatResultsDigest(results, baselineMode ? 4500 : 2600);
        StringBuilder sopBlock = new StringBuilder();
        if (!baselineMode && ragMatches != null && !ragMatches.isEmpty()) {
            sopBlock.append("\n【参考排障 SOP（RAG）】\n");
            for (SopKnowledgeBaseService.SopMatch m : ragMatches) {
                sopBlock.append("- [").append(m.entry().id()).append("] ").append(m.entry().title())
                        .append("：").append(m.entry().remediation()).append("\n");
            }
        }

        if (llmClientService.isRealLlmUsable(model)) {
            try {
                String sys = "你是用户的本机智能巡检助手。严格依据下方真实执行结果（和可选的 SOP 参考），用 3~6 行简洁中文直接回答用户问题："
                        + "1) 若存在异常或报错，明确指出根因实体（进程名/错误类型/端口/文件路径）和具体数值，并结合 SOP 给 1~2 条可执行建议；"
                        + "2) 若日志或指标检查无异常（错误 0 条），明确判定为正常，禁止强行编造故障；"
                        + "3) 若搜索结果显示“命中 N 项（N>0）”，明确回答已找到并引用命中的原文片段；"
                        + "4) 若触发安全拦截，直接说明已按安全护栏拦截及原因。";
                String usr = "用户提问：" + userPrompt + "\n真实执行结果：\n" + digest + sopBlock;
                return llmClientService.chatCompletionAudited(model, sys, usr, requestId, sessionId, "SYNTHESIS").content();
            } catch (Exception e) {
                log.warn("Synthesis LLM fallback [requestId={}]: {}", requestId, e.getMessage());
            }
        }

        return (digest + sopBlock).trim();
    }

    @SuppressWarnings("unchecked")
    private String formatResultsDigest(List<SkillExecutionResult> results, int maxChars) {
        StringBuilder sb = new StringBuilder();
        for (SkillExecutionResult r : results) {
            if (!r.isSuccess()) {
                sb.append("- ").append(r.getSkillName()).append("（执行失败/拦截）：").append(r.getPlainSummary()).append("\n");
                continue;
            }
            Map<String, Object> raw = r.getRawData();
            String action = raw != null ? String.valueOf(raw.getOrDefault("action", "")) : "";
            if ("log_analyze".equals(action) && raw.get("compactDigest") != null) {
                sb.append(raw.get("compactDigest")).append("\n");
            } else if ("list".equals(action)) {
                sb.append("目录：").append(raw.get("directory")).append("（共 ").append(raw.get("count")).append(" 项）\n");
                List<Map<String, Object>> entries = (List<Map<String, Object>>) raw.get("entries");
                if (entries != null) {
                    for (Map<String, Object> item : entries) {
                        sb.append("- [").append("dir".equals(item.get("type")) ? "目录" : "文件").append("] ")
                                .append(item.get("name"));
                        if (!"dir".equals(item.get("type"))) sb.append(" (").append(item.get("sizeReadable")).append(")");
                        sb.append("\n");
                    }
                }
            } else if ("read".equals(action)) {
                sb.append("文件：").append(raw.get("path")).append("（共 ").append(raw.get("totalLines")).append(" 行）\n");
                sb.append(raw.getOrDefault("content", "")).append("\n");
            } else if ("search".equals(action)) {
                Object kw = raw.get("keyword");
                sb.append("搜索结果（目录：").append(raw.get("directory"));
                if (kw != null && !String.valueOf(kw).isBlank()) sb.append("，关键词「").append(kw).append("」");
                sb.append("，命中 ").append(raw.get("count")).append(" 项）：\n");
                List<Map<String, Object>> matches = (List<Map<String, Object>>) raw.get("matches");
                if (matches != null) {
                    for (Map<String, Object> m : matches) {
                        sb.append("- ").append(m.get("path"));
                        if (m.get("line") != null) {
                            sb.append(" 第").append(m.get("line")).append("行");
                            if (m.get("column") != null) sb.append("第").append(m.get("column")).append("列");
                            sb.append(" → 命中片段：").append(m.get("snippet"));
                        }
                        sb.append("\n");
                    }
                }
            } else if ("rag_sop".equals(action)) {
                sb.append("SOP 检索：").append(r.getPlainSummary()).append("\n");
                List<Map<String, Object>> matches = (List<Map<String, Object>>) raw.get("matches");
                if (matches != null) {
                    for (Map<String, Object> m : matches) {
                        sb.append("- [").append(m.get("id")).append("] ").append(m.get("title"))
                                .append("：").append(m.get("remediation")).append("\n");
                    }
                }
            } else {
                sb.append("- ").append(r.getSkillName())
                        .append("（").append("HEALTHY".equals(r.getLevel()) ? "通过" : "不通过").append("）：")
                        .append(r.getPlainSummary()).append("\n");
                if ("host_process_top".equals(r.getSkillKey()) && raw != null) {
                    sb.append("  Top CPU 进程：").append(raw.get("topByCpu")).append("\n");
                    sb.append("  Top 内存进程：").append(raw.get("topByMemory")).append("\n");
                }
            }
        }
        String text = sb.toString();
        return text.length() > maxChars ? text.substring(0, maxChars) + "\n...(其余内容已截断)" : text;
    }

    private String buildRagQueryFromResults(String userPrompt, List<SkillExecutionResult> results) {
        StringBuilder q = new StringBuilder(userPrompt != null ? userPrompt : "");
        for (SkillExecutionResult r : results) {
            if (!r.isSuccess() || !"HEALTHY".equals(r.getLevel())) {
                q.append(" ").append(r.getSkillName()).append(" ").append(r.getPlainSummary());
                if (r.getRawData() != null && r.getRawData().get("compactDigest") != null) {
                    String d = String.valueOf(r.getRawData().get("compactDigest"));
                    q.append(" ").append(d.length() > 300 ? d.substring(0, 300) : d);
                }
            }
        }
        return q.toString();
    }

    private List<SkillDefinition> defaultFullSkills(List<SkillDefinition> enabled) {
        List<SkillDefinition> full = enabled.stream()
                .filter(s -> !"host_uptime_shell".equals(s.getSkillKey()))
                .filter(s -> "BUILTIN_OSHI".equals(s.getExecutionType()))
                .collect(Collectors.toList());
        return full.isEmpty() ? enabled : full;
    }

    private LlmModel resolveModel(Long modelId) {
        if (modelId != null) {
            Optional<LlmModel> chosen = modelRepository.findById(modelId);
            if (chosen.isPresent() && Boolean.TRUE.equals(chosen.get().getEnabled())) {
                return chosen.get();
            }
        }
        return modelRepository.findFirstByIsDefaultTrueAndEnabledTrue()
                .or(() -> modelRepository.findFirstByEnabledTrueOrderByIdAsc())
                .orElse(null);
    }

    private LlmModel resolvePreferredChatModel(LlmModel chosen) {
        if (llmClientService.isRealLlmUsable(chosen)) {
            return chosen;
        }
        List<LlmModel> all = modelRepository.findAll();
        if (all != null) {
            for (LlmModel m : all) {
                if (Boolean.TRUE.equals(m.getEnabled()) && llmClientService.isRealLlmUsable(m)) {
                    return m;
                }
            }
        }
        return chosen;
    }

    private String buildSkillCommand(SkillDefinition skill, Map<String, Object> runtimeArgs) {
        String type = skill.getExecutionType();
        if ("BUILTIN_OSHI".equals(type)) {
            return "oshi.collect --skill " + skill.getSkillKey() + " --readonly";
        }
        if ("LOCAL_FILE".equals(type)) {
            String pathArg = runtimeArgs != null && runtimeArgs.get("path") != null
                    ? " --path " + runtimeArgs.get("path")
                    : (runtimeArgs != null && runtimeArgs.get("directory") != null ? " --dir " + runtimeArgs.get("directory") : "");
            return "local.fs --skill " + skill.getSkillKey() + pathArg;
        }
        if ("LOG_ANALYZE".equals(type)) {
            String pathArg = runtimeArgs != null && runtimeArgs.get("path") != null ? " --path " + runtimeArgs.get("path") : "";
            return "log.drain --skill " + skill.getSkillKey() + pathArg;
        }
        if ("RAG_SOP".equals(type)) {
            return "rag.sop --skill " + skill.getSkillKey();
        }
        if ("READONLY_SHELL".equals(type)) {
            return "shell.whitelist --skill " + skill.getSkillKey();
        }
        String urlArg = runtimeArgs != null && runtimeArgs.get("url") != null ? " --url " + runtimeArgs.get("url") : "";
        return "http.probe --skill " + skill.getSkillKey() + urlArg;
    }

    private String buildExecutionDedupKey(String skillKey, Map<String, Object> args) {
        if ("local_log_inspect".equals(skillKey) || "local_file_read".equals(skillKey) || "local_http_probe".equals(skillKey)) {
            Object p = args != null ? (args.get("path") != null ? args.get("path") : args.get("url")) : "";
            return skillKey + "|" + String.valueOf(p).trim();
        }
        if ("host_cpu_inspect".equals(skillKey) || "host_memory_inspect".equals(skillKey)
                || "host_disk_inspect".equals(skillKey) || "host_process_top".equals(skillKey)
                || "host_network_inspect".equals(skillKey) || "host_system_overview".equals(skillKey)) {
            return skillKey;
        }
        return skillKey + "|" + toSafeJson(args);
    }

    private String toSafeJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            return "{}";
        }
    }

    private void sendEvent(SseEmitter emitter, String eventName, Object data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(data));
        } catch (Exception e) {
            log.debug("SSE send skipped (client likely disconnected): {}", e.getMessage());
        }
    }
}
