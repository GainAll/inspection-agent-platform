package com.inspection.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.agent.dto.AgentChatRequest;
import com.inspection.agent.dto.SkillExecutionResult;
import com.inspection.agent.entity.ChatMessage;
import com.inspection.agent.entity.LlmModel;
import com.inspection.agent.entity.SkillDefinition;
import com.inspection.agent.repository.ChatMessageRepository;
import com.inspection.agent.repository.LlmModelRepository;
import com.inspection.agent.repository.SkillDefinitionRepository;
import com.inspection.agent.service.*;
import com.inspection.agent.service.AgentOrchestratorService.RouteDecision;
import com.inspection.agent.service.AgentOrchestratorService.RouteMode;
import com.inspection.agent.skill.HostMetricsCollector;
import com.inspection.agent.skill.LocalFileSkillExecutor;
import com.inspection.agent.skill.LogAnomalyAnalyzer;
import com.inspection.agent.skill.SkillExecutorService;
import com.inspection.agent.skill.WhitelistCommandGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AgentBusinessLogicTest {

    @Mock
    private SkillDefinitionRepository skillRepository;
    @Mock
    private LlmModelRepository modelRepository;
    @Mock
    private ChatMessageRepository chatMessageRepository;
    @Mock
    private SkillExecutorService skillExecutor;
    @Mock
    private ReportSynthesizerService reportSynthesizer;
    @Mock
    private InspectionReportService reportService;
    @Mock
    private LlmClientService llmClientService;
    @Mock
    private HostMetricsCollector hostMetricsCollector;

    private AgentOrchestratorService orchestrator;
    private WhitelistCommandGuard commandGuard;
    private LocalFileSkillExecutor localFileExecutor;
    private LogAnomalyAnalyzer logAnalyzer;
    private SopKnowledgeBaseService sopService;
    private SkillExecutorService realSkillExecutor;
    private List<SkillDefinition> enabledSkills;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        orchestrator = new AgentOrchestratorService(
                skillRepository,
                modelRepository,
                chatMessageRepository,
                skillExecutor,
                reportSynthesizer,
                reportService,
                llmClientService,
                mapper
        );
        commandGuard = new WhitelistCommandGuard();
        localFileExecutor = new LocalFileSkillExecutor();
        logAnalyzer = new LogAnomalyAnalyzer(localFileExecutor);
        sopService = new SopKnowledgeBaseService();
        realSkillExecutor = new SkillExecutorService(
                hostMetricsCollector, commandGuard, localFileExecutor, logAnalyzer, sopService, mapper
        );
        enabledSkills = List.of(
                buildSkill("host_cpu_inspect", "本机 CPU 与负载巡检", "COMPUTE", "BUILTIN_OSHI"),
                buildSkill("host_memory_inspect", "本机内存与交换空间巡检", "MEMORY", "BUILTIN_OSHI"),
                buildSkill("host_disk_inspect", "本机磁盘容量巡检", "STORAGE", "BUILTIN_OSHI"),
                buildSkill("host_process_top", "高占用进程排行巡检", "PROCESS", "BUILTIN_OSHI"),
                buildSkill("host_network_inspect", "本机网络接口与流量巡检", "NETWORK", "BUILTIN_OSHI"),
                buildSkill("host_system_overview", "主机基础信息与运行时长", "SYSTEM", "BUILTIN_OSHI"),
                buildSkill("host_uptime_shell", "白名单只读命令示例（uptime）", "SYSTEM", "READONLY_SHELL"),
                buildSkill("local_file_list", "本地目录浏览", "FILE", "LOCAL_FILE"),
                buildSkill("local_file_read", "本地文件读取", "FILE", "LOCAL_FILE"),
                buildSkill("local_file_search", "本地文件搜索", "FILE", "LOCAL_FILE"),
                buildSkill("local_file_write", "本地文件写入保存", "FILE", "LOCAL_FILE"),
                buildSkill("local_log_inspect", "本地日志异常聚合分析", "FILE", "LOG_ANALYZE"),
                buildSkill("local_http_probe", "本机服务 HTTP 探活", "NETWORK", "HTTP_GET"),
                buildSkill("sop_knowledge_search", "本机排障知识库检索（RAG）", "SYSTEM", "RAG_SOP")
        );
    }

    @Test
    @DisplayName("Test 1: Free chat routes to CHAT and invokes real LLM")
    void testFreeChatAllowedWithoutChitchatGuard() {
        for (String prompt : List.of("你好", "hi", "讲个笑话", "今天天气怎么样", "写首诗")) {
            RouteDecision decision = orchestrator.classifyIntentForTest(prompt, enabledSkills);
            assertEquals(RouteMode.CHAT, decision.mode());
            assertTrue(decision.skillKeys().isEmpty());
        }

        LlmModel ollama = new LlmModel();
        ollama.setId(2L);
        ollama.setName("本机 Ollama");
        ollama.setProvider("OLLAMA");
        ollama.setBaseUrl("http://127.0.0.1:11434/v1");
        ollama.setModelName("qwen2.5:7b");
        ollama.setEnabled(true);
        ollama.setIsDefault(true);

        when(chatMessageRepository.findBySessionIdOrderByCreatedAtAsc("s-chat")).thenReturn(List.of());
        when(chatMessageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage msg = inv.getArgument(0);
            if (msg.getId() == null) msg.setId("user".equals(msg.getRole()) ? 10L : 11L);
            return msg;
        });
        when(modelRepository.findFirstByIsDefaultTrueAndEnabledTrue()).thenReturn(Optional.of(ollama));
        when(skillRepository.findByEnabledTrueOrderBySortOrderAscIdAsc()).thenReturn(enabledSkills);
        when(llmClientService.isRealLlmUsable(ollama)).thenReturn(true);
        when(llmClientService.chatCompletionAudited(eq(ollama), anyString(), eq("讲个笑话"), any(), any(), eq("ROUTE")))
                .thenReturn(new LlmClientService.LlmCallResult(
                        "{\"mode\":\"CHAT\",\"skills\":[],\"args\":{},\"think\":\"自由闲聊\"}", 50, 20, 70, 100L, "qwen2.5:7b"));
        when(llmClientService.chatMessagesAudited(eq(ollama), anyList(), any(), any(), eq("CHAT")))
                .thenReturn(new LlmClientService.LlmCallResult(
                        "为什么程序员喜欢秋天？因为夏天有 bugs。", 40, 20, 60, 120L, "qwen2.5:7b"));
        when(reportService.findLatest()).thenReturn(Optional.empty());

        AgentChatRequest req = new AgentChatRequest();
        req.setSessionId("s-chat");
        req.setMessage("讲个笑话");

        orchestrator.streamInspection(req);

        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(chatMessageRepository, timeout(2500).times(2)).save(msgCaptor.capture());

        ChatMessage assistantReply = msgCaptor.getAllValues().stream()
                .filter(m -> "assistant".equals(m.getRole()))
                .findFirst()
                .orElseThrow();

        assertEquals("为什么程序员喜欢秋天？因为夏天有 bugs。", assistantReply.getContent());
        verifyNoInteractions(skillExecutor);
    }

    @Test
    @DisplayName("Test 2: True multi-step ReAct loop executes follow-up skill driven by Observation")
    void testTrueMultiStepReActLoop() {
        LlmModel ollama = new LlmModel();
        ollama.setId(2L);
        ollama.setName("本机 Ollama");
        ollama.setProvider("OLLAMA");
        ollama.setBaseUrl("http://127.0.0.1:11434/v1");
        ollama.setModelName("qwen2.5:7b");
        ollama.setEnabled(true);
        ollama.setIsDefault(true);

        when(chatMessageRepository.findBySessionIdOrderByCreatedAtAsc("s-react")).thenReturn(List.of());
        when(chatMessageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage msg = inv.getArgument(0);
            if (msg.getId() == null) msg.setId("user".equals(msg.getRole()) ? 20L : 21L);
            return msg;
        });
        when(modelRepository.findFirstByIsDefaultTrueAndEnabledTrue()).thenReturn(Optional.of(ollama));
        when(skillRepository.findByEnabledTrueOrderBySortOrderAscIdAsc()).thenReturn(enabledSkills);
        when(llmClientService.isRealLlmUsable(ollama)).thenReturn(true);

        // 1. Initial route picks only host_cpu_inspect
        when(llmClientService.chatCompletionAudited(eq(ollama), anyString(), anyString(), any(), any(), eq("ROUTE")))
                .thenReturn(new LlmClientService.LlmCallResult(
                        "{\"mode\":\"QUERY_SKILL\",\"skills\":[\"host_cpu_inspect\"],\"args\":{},\"think\":\"先查CPU\"}", 50, 20, 70, 50L, "qwen2.5:7b"));

        // 2. First skill returns CRITICAL CPU
        SkillExecutionResult cpuBad = new SkillExecutionResult();
        cpuBad.setSkillKey("host_cpu_inspect");
        cpuBad.setSkillName("本机 CPU 与负载巡检");
        cpuBad.setSuccess(true);
        cpuBad.setLevel("CRITICAL");
        cpuBad.setPlainSummary("占用 96.5%（10核），超出阈值");
        cpuBad.setRawData(Map.of("cpuUsagePercent", 96.5));

        SkillExecutionResult procRes = new SkillExecutionResult();
        procRes.setSkillKey("host_process_top");
        procRes.setSkillName("高占用进程排行巡检");
        procRes.setSuccess(true);
        procRes.setLevel("HEALTHY");
        procRes.setPlainSummary("内存最高 chaos_cpu_worker");
        procRes.setRawData(Map.of("topByCpu", List.of(Map.of("name", "chaos_cpu_worker", "cpuPercent", 94.0))));

        when(skillExecutor.execute(argThat(s -> s != null && "host_cpu_inspect".equals(s.getSkillKey())), anyMap()))
                .thenReturn(cpuBad);
        when(skillExecutor.execute(argThat(s -> s != null && "host_process_top".equals(s.getSkillKey())), anyMap()))
                .thenReturn(procRes);

        // 3. ReAct reflection step 1 asks for host_process_top; step 2 says done=true
        when(llmClientService.chatCompletionAudited(eq(ollama), anyString(), anyString(), any(), any(), eq("REACT_PLAN")))
                .thenReturn(new LlmClientService.LlmCallResult(
                        "{\"done\":false,\"nextSkill\":\"host_process_top\",\"args\":{},\"thought\":\"CPU高达96.5%，需追查高占用进程\"}", 80, 30, 110, 60L, "qwen2.5:7b"))
                .thenReturn(new LlmClientService.LlmCallResult(
                        "{\"done\":true,\"thought\":\"已定位元凶进程 chaos_cpu_worker\"}", 100, 20, 120, 50L, "qwen2.5:7b"));

        when(llmClientService.chatCompletionAudited(eq(ollama), anyString(), anyString(), any(), any(), eq("SYNTHESIS")))
                .thenReturn(new LlmClientService.LlmCallResult(
                        "根因已定位：chaos_cpu_worker 占用 94% CPU。", 120, 30, 150, 80L, "qwen2.5:7b"));

        AgentChatRequest req = new AgentChatRequest();
        req.setSessionId("s-react");
        req.setMessage("排查为什么 CPU 卡顿");
        orchestrator.streamInspection(req);

        verify(skillExecutor, timeout(2500).times(1))
                .execute(argThat(s -> s != null && "host_cpu_inspect".equals(s.getSkillKey())), anyMap());
        verify(skillExecutor, timeout(2500).times(1))
                .execute(argThat(s -> s != null && "host_process_top".equals(s.getSkillKey())), anyMap());
        verify(chatMessageRepository, timeout(2500).times(2)).save(any(ChatMessage.class));
    }

    @Test
    @DisplayName("Test 3: Read/Write file sandboxes, symlink escape prevention, and parameter isolation")
    void testSecuritySandboxesAndParameterIsolation() throws Exception {
        // Read sandbox blocks /etc/passwd and ~/.ssh/id_rsa
        assertThrows(SecurityException.class, () -> localFileExecutor.resolvePath("/etc/passwd", false));
        assertThrows(SecurityException.class, () -> localFileExecutor.resolvePath("~/.ssh/id_rsa", false));
        // Write sandbox blocks /etc/hosts and ~/.ssh/authorized_keys
        assertThrows(SecurityException.class, () -> localFileExecutor.resolvePath("/etc/hosts", true));
        assertThrows(SecurityException.class, () -> localFileExecutor.resolvePath("~/.ssh/authorized_keys", true));

        // Symlink escape test: symlink inside /tmp pointing to /etc/passwd MUST be blocked via toRealPath()
        Path symlink = Path.of("/tmp", "agent-symlink-escape-" + System.nanoTime());
        try {
            Files.createSymbolicLink(symlink, Path.of("/etc/passwd"));
            assertThrows(SecurityException.class, () -> localFileExecutor.resolvePath(symlink.toString(), false));
        } finally {
            Files.deleteIfExists(symlink);
        }

        // Command guard blocks find -exec / -delete and sensitive paths
        assertEquals(List.of("ls", "-la"), commandGuard.validateAndParse("ls -la"));
        assertThrows(SecurityException.class, () -> commandGuard.validateAndParse("find . -delete"));
        assertThrows(SecurityException.class, () -> commandGuard.validateAndParse("find . -exec rm {} +"));
        assertThrows(SecurityException.class, () -> commandGuard.validateAndParse("cat /etc/passwd"));
        assertThrows(SecurityException.class, () -> commandGuard.validateAndParse("cat ~/.ssh/id_rsa"));

        // Parameter isolation: runtimeArgs MUST NOT overwrite trusted `command` in READONLY_SHELL skill
        SkillDefinition shellSkill = buildSkill("host_uptime_shell", "uptime", "SYSTEM", "READONLY_SHELL");
        shellSkill.setConfigJson("{\"command\":\"uptime\"}");
        SkillExecutionResult res = realSkillExecutor.execute(shellSkill, Map.of("command", "rm -rf /"));
        assertTrue(res.isSuccess(), "Trusted command 'uptime' should still execute safely without being overwritten");
        assertEquals("uptime", res.getRawData().get("command"));

        // SSRF metadata IP blocked in HTTP_GET
        SkillDefinition httpSkill = buildSkill("local_http_probe", "probe", "NETWORK", "HTTP_GET");
        httpSkill.setConfigJson("{\"url\":\"\"}");
        SkillExecutionResult ssrfRes = realSkillExecutor.execute(httpSkill, Map.of("url", "http://169.254.169.254/latest/meta-data/"));
        assertFalse(ssrfRes.isSuccess());
        assertTrue(ssrfRes.getErrorMessage().contains("安全拦截"));
    }

    @Test
    @DisplayName("Test 4: Drain-style LogAnomalyAnalyzer compresses repetitive logs and catches real errors cleanly")
    void testLogAnomalyCompressionAndNormalFpr() throws Exception {
        Path tmpLog = Files.createTempFile(Path.of("/tmp"), "agent-log-test-", ".log");
        Path healthyLog = Files.createTempFile(Path.of("/tmp"), "agent-healthy-", ".log");
        try {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 150; i++) {
                sb.append("2026-12-26 14:00:0").append(i % 10)
                        .append(" INFO [worker-").append(i).append("] Health check passed from 192.168.1.")
                        .append((i % 200) + 1).append(" latency=12ms\n");
            }
            for (int i = 0; i < 6; i++) {
                sb.append("2026-12-26 14:01:0").append(i)
                        .append(" ERROR [sshd] Failed password for invalid user admin from 10.20.30.")
                        .append(i + 1).append(" port 5234").append(i).append(" ssh2\n");
            }
            Files.writeString(tmpLog, sb.toString());

            SkillExecutionResult errRes = new SkillExecutionResult();
            logAnalyzer.execute(Map.of("path", tmpLog.toString()), errRes);
            assertEquals("CRITICAL", errRes.getLevel());
            assertEquals(6, errRes.getRawData().get("errorCount"));
            double ratio = (Double) errRes.getRawData().get("compressionRatioPercent");
            assertTrue(ratio > 70.0, "Log compression ratio should exceed 70%, got " + ratio);

            // Healthy log MUST return HEALTHY (0 false positive)
            Files.writeString(healthyLog,
                    "2026-12-26 14:00:01 INFO Server started cleanly on port 8080\n"
                            + "2026-12-26 14:00:02 INFO Heartbeat OK\n");
            SkillExecutionResult okRes = new SkillExecutionResult();
            logAnalyzer.execute(Map.of("path", healthyLog.toString()), okRes);
            assertEquals("HEALTHY", okRes.getLevel());
            assertEquals(0, okRes.getRawData().get("errorCount"));
        } finally {
            Files.deleteIfExists(tmpLog);
            Files.deleteIfExists(healthyLog);
        }
    }

    @Test
    @DisplayName("Test 5: SOP RAG retrieval + Scheduled baseline state-flip alerting")
    void testSopRagAndBaselineStateFlip() {
        List<SopKnowledgeBaseService.SopMatch> sshHits = sopService.retrieve("SSH Failed password invalid user 暴力破解", 2);
        assertFalse(sshHits.isEmpty());
        assertEquals("SOP-SSH-01", sshHits.get(0).entry().id());

        List<SopKnowledgeBaseService.SopMatch> httpHits = sopService.retrieve("502 Bad Gateway Connection refused 端口冲突", 2);
        assertFalse(httpHits.isEmpty());
        assertTrue(httpHits.get(0).entry().id().startsWith("SOP-"));

        // Baseline flip: HEALTHY -> CRITICAL alerts; CRITICAL -> CRITICAL suppresses alert storm!
        assertTrue(ScheduledTaskService.isBaselineStateFlipWorse("HEALTHY", "ATTENTION"));
        assertTrue(ScheduledTaskService.isBaselineStateFlipWorse("ATTENTION", "CRITICAL"));
        assertFalse(ScheduledTaskService.isBaselineStateFlipWorse("CRITICAL", "CRITICAL"));
        assertFalse(ScheduledTaskService.isBaselineStateFlipWorse("CRITICAL", "HEALTHY"));
    }

    @Test
    @DisplayName("Test 6: Full REPORT routing includes ONLY core OSHI telemetry skills")
    void testFullReportRouting() {
        List<String> expectedCoreSkills = List.of(
                "host_cpu_inspect",
                "host_memory_inspect",
                "host_disk_inspect",
                "host_process_top",
                "host_network_inspect",
                "host_system_overview"
        );
        for (String prompt : List.of("巡检本机服务器", "帮我生成一份本机体检报告")) {
            RouteDecision decision = orchestrator.classifyIntentForTest(prompt, enabledSkills);
            assertEquals(RouteMode.REPORT, decision.mode());
            assertEquals(expectedCoreSkills, decision.skillKeys());
        }
    }

    private SkillDefinition buildSkill(String key, String name, String category, String execType) {
        SkillDefinition s = new SkillDefinition();
        s.setSkillKey(key);
        s.setName(name);
        s.setCategory(category);
        s.setDescription(name);
        s.setExecutionType(execType);
        s.setEnabled(true);
        return s;
    }
}
