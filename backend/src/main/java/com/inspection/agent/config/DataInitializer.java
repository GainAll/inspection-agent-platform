package com.inspection.agent.config;

import com.inspection.agent.entity.LlmModel;
import com.inspection.agent.entity.SkillDefinition;
import com.inspection.agent.repository.LlmModelRepository;
import com.inspection.agent.repository.SkillDefinitionRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DataInitializer implements CommandLineRunner {

    private final LlmModelRepository modelRepository;
    private final SkillDefinitionRepository skillRepository;

    public DataInitializer(LlmModelRepository modelRepository, SkillDefinitionRepository skillRepository) {
        this.modelRepository = modelRepository;
        this.skillRepository = skillRepository;
    }

    @Override
    public void run(String... args) {
        seedModels();
        seedSkills();
    }

    private void seedModels() {
        if (modelRepository.count() > 0) {
            return;
        }
        LlmModel builtin = new LlmModel();
        builtin.setName("内置巡检推理引擎（免 Key 即用）");
        builtin.setProvider("BUILTIN_RULE");
        builtin.setBaseUrl("local://rule-engine");
        builtin.setModelName("inspection-rule-v1");
        builtin.setTemperature(0.1);
        builtin.setMaxTokens(2048);
        builtin.setEnabled(true);
        builtin.setIsDefault(true);
        builtin.setDescription("内置确定性 Plan+ReAct 推理与低认知负载报告生成器，无需配置 API Key 即可开箱体验全部巡检闭环。");

        LlmModel ollama = new LlmModel();
        ollama.setName("本机 Ollama（Qwen2.5 离线模型）");
        ollama.setProvider("OLLAMA");
        ollama.setBaseUrl("http://127.0.0.1:11434/v1");
        ollama.setApiKey("ollama");
        ollama.setModelName("qwen2.5:7b");
        ollama.setTemperature(0.2);
        ollama.setMaxTokens(2048);
        ollama.setEnabled(true);
        ollama.setIsDefault(false);
        ollama.setDescription("通过 OpenAI 兼容协议直连本机 Ollama，数据完全不出本机，适合离线内网巡检。");

        LlmModel deepseek = new LlmModel();
        deepseek.setName("DeepSeek Chat（OpenAI 兼容）");
        deepseek.setProvider("DEEPSEEK");
        deepseek.setBaseUrl("https://api.deepseek.com/v1");
        deepseek.setApiKey("");
        deepseek.setModelName("deepseek-chat");
        deepseek.setTemperature(0.2);
        deepseek.setMaxTokens(2048);
        deepseek.setEnabled(true);
        deepseek.setIsDefault(false);
        deepseek.setDescription("填写 DeepSeek API Key 后设为默认，即可使用大模型增强自然语言意图理解与深度报告润色。");

        LlmModel qwen = new LlmModel();
        qwen.setName("阿里云百炼 Qwen-Plus");
        qwen.setProvider("QWEN");
        qwen.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
        qwen.setApiKey("");
        qwen.setModelName("qwen-plus");
        qwen.setTemperature(0.2);
        qwen.setMaxTokens(2048);
        qwen.setEnabled(true);
        qwen.setIsDefault(false);
        qwen.setDescription("通义千问 OpenAI 兼容接口模板，填入 DashScope API Key 即可启用。");

        modelRepository.saveAll(List.of(builtin, ollama, deepseek, qwen));
    }

    private void seedSkills() {
        List<SkillDefinition> defaults = List.of(
                createSkill(
                        "host_cpu_inspect",
                        "本机 CPU 与负载巡检",
                        "COMPUTE",
                        "基于 OSHI 采集本机 CPU 实时占用率、物理/逻辑核心数、系统 1/5/15 分钟平均负载，并按阈值判断算力健康度。",
                        "BUILTIN_OSHI",
                        "{\"metric\":\"cpu\",\"warnThreshold\":70,\"criticalThreshold\":88}",
                        "{\"type\":\"object\",\"properties\":{}}",
                        "重点关注 CPU 总利用率是否持续高于告警阈值，以及 1 分钟负载是否超过逻辑核数。",
                        "SAFE",
                        true,
                        1
                ),
                createSkill(
                        "host_memory_inspect",
                        "本机内存与交换空间巡检",
                        "MEMORY",
                        "采集物理内存总量、已用/可用内存、内存占用百分比以及 Swap 交换空间使用情况，评估内存压力。",
                        "BUILTIN_OSHI",
                        "{\"metric\":\"memory\",\"warnThreshold\":75,\"criticalThreshold\":90}",
                        "{\"type\":\"object\",\"properties\":{}}",
                        "macOS 会主动利用空闲内存做文件缓存，需重点关注可用内存比例与 Swap 是否开始大幅增长。",
                        "SAFE",
                        true,
                        2
                ),
                createSkill(
                        "host_disk_inspect",
                        "本机磁盘容量巡检",
                        "STORAGE",
                        "扫描本机核心挂载卷（如根分区 /）的总容量、可用空间与使用率，提前发现磁盘爆满风险。",
                        "BUILTIN_OSHI",
                        "{\"metric\":\"disk\",\"warnThreshold\":78,\"criticalThreshold\":90}",
                        "{\"type\":\"object\",\"properties\":{}}",
                        "过滤虚拟只读挂载卷，聚焦真实读写分区剩余容量，给出清理建议。",
                        "SAFE",
                        true,
                        3
                ),
                createSkill(
                        "host_process_top",
                        "高占用进程排行巡检",
                        "PROCESS",
                        "采集当前 CPU 占用 Top 5 和内存占用 Top 5 进程，帮助快速定位导致卡顿或风扇狂转的罪魁祸首。",
                        "BUILTIN_OSHI",
                        "{\"metric\":\"process\",\"topN\":5}",
                        "{\"type\":\"object\",\"properties\":{\"topN\":{\"type\":\"integer\",\"default\":5}}}",
                        "结合 CPU 和内存占用最高的进程名称，直接点名提醒用户关注。",
                        "SAFE",
                        true,
                        4
                ),
                createSkill(
                        "host_network_inspect",
                        "本机网络接口与流量巡检",
                        "NETWORK",
                        "采集本机活跃网卡、IP 地址、实时收发速率及累计错误丢包数，确认网络链路稳定。",
                        "BUILTIN_OSHI",
                        "{\"metric\":\"network\",\"errorWarnCount\":100}",
                        "{\"type\":\"object\",\"properties\":{}}",
                        "确认是否存在活跃网络接口以及丢包/错误包异常增长。",
                        "SAFE",
                        true,
                        5
                ),
                createSkill(
                        "host_system_overview",
                        "主机基础信息与运行时长",
                        "SYSTEM",
                        "获取主机名、操作系统版本、CPU 型号、连续运行时间（Uptime）与总进程/线程数。",
                        "BUILTIN_OSHI",
                        "{\"metric\":\"system\",\"uptimeWarnDays\":30}",
                        "{\"type\":\"object\",\"properties\":{}}",
                        "用于报告头部的设备画像，若连续运行超过 30 天可温和提醒择机重启释放碎片。",
                        "SAFE",
                        true,
                        6
                ),
                createSkill(
                        "host_uptime_shell",
                        "白名单只读命令示例（uptime）",
                        "SYSTEM",
                        "演示经过白名单安全校验的本机只读 Shell 命令 Skill，读取系统负载与在线用户概况。",
                        "READONLY_SHELL",
                        "{\"command\":\"uptime\"}",
                        "{\"type\":\"object\",\"properties\":{}}",
                        "通过白名单校验后执行的只读诊断命令，严禁管道与写操作。",
                        "READONLY_CMD",
                        false,
                        7
                ),
                createSkill(
                        "local_file_list",
                        "本地目录浏览",
                        "FILE",
                        "列出本机指定目录（如当前项目目录、桌面、下载或任意路径）下的文件与子目录列表及大小。",
                        "LOCAL_FILE",
                        "{\"action\":\"list\",\"path\":\".\",\"limit\":50}",
                        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\",\"description\":\"目录路径，如 .、~/Desktop、/Users/will/Desktop\"},\"showHidden\":{\"type\":\"boolean\",\"default\":false}}}",
                        "直观列出目录内文件、文件夹与大小。",
                        "SAFE",
                        true,
                        8
                ),
                createSkill(
                        "local_file_read",
                        "本地文件读取",
                        "FILE",
                        "读取本机文本文件、配置文件、代码或日志内容，支持指定路径与起始行号。",
                        "LOCAL_FILE",
                        "{\"action\":\"read\",\"path\":\"start.sh\",\"startLine\":1,\"maxLines\":120}",
                        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\",\"description\":\"本地文件路径\"},\"startLine\":{\"type\":\"integer\",\"default\":1},\"maxLines\":{\"type\":\"integer\",\"default\":120}}}",
                        "严格基于真实读取到的文件内容作答，不编造未出现的信息。",
                        "SAFE",
                        true,
                        9
                ),
                createSkill(
                        "local_file_search",
                        "本地文件搜索",
                        "FILE",
                        "在指定本地目录递归按文件名通配符或关键词检索文件与代码内容。",
                        "LOCAL_FILE",
                        "{\"action\":\"search\",\"directory\":\".\",\"pattern\":\"*\",\"keyword\":\"\"}",
                        "{\"type\":\"object\",\"properties\":{\"directory\":{\"type\":\"string\",\"default\":\".\"},\"pattern\":{\"type\":\"string\",\"default\":\"*\"},\"keyword\":{\"type\":\"string\",\"description\":\"文件名或内容关键词\"}}}",
                        "返回匹配的文件路径及命中的行摘要。",
                        "SAFE",
                        true,
                        10
                ),
                createSkill(
                        "local_file_write",
                        "本地文件写入保存",
                        "FILE",
                        "将巡检结果、笔记或文本内容写入或追加到用户家目录内的本地文件。",
                        "LOCAL_FILE",
                        "{\"action\":\"write\",\"path\":\"agent-note.md\",\"content\":\"\",\"append\":false}",
                        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\",\"description\":\"目标文件路径（需位于用户家目录内）\"},\"content\":{\"type\":\"string\",\"description\":\"写入内容\"},\"append\":{\"type\":\"boolean\",\"default\":false}}}",
                        "仅允许写入用户家目录内非敏感路径，并返回实际写入路径与字数。",
                        "WRITE_LOCAL",
                        true,
                        11
                ),
                createSkill(
                        "local_log_inspect",
                        "本地日志异常聚合分析",
                        "FILE",
                        "对本机或 LogHub 运维日志执行模板聚类去重与异常提取，高比例压缩上下文并精准定位 ERROR/WARN 根因。",
                        "LOG_ANALYZE",
                        "{\"path\":\"backend.log\",\"maxLines\":3000}",
                        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\",\"description\":\"日志文件路径\"},\"maxLines\":{\"type\":\"integer\",\"default\":3000},\"keyword\":{\"type\":\"string\",\"description\":\"可选聚焦关键词\"}}}",
                        "基于模板聚类摘要判断是否存在真实异常，零错误时明确输出正常避免误报。",
                        "SAFE",
                        true,
                        12
                ),
                createSkill(
                        "local_http_probe",
                        "本机服务 HTTP 探活",
                        "NETWORK",
                        "探测本机运行中的 Web/API 端口健康状态与响应耗时（默认屏蔽云元数据 IP 防 SSRF）。",
                        "HTTP_GET",
                        "{\"url\":\"\"}",
                        "{\"type\":\"object\",\"properties\":{\"url\":{\"type\":\"string\",\"description\":\"待探测的 http://127.0.0.1:端口/路径 地址\"}}}",
                        "返回 HTTP 响应耗时或连接拒绝/5xx 错误，便于进一步排查日志与进程。",
                        "EXTERNAL_HTTP",
                        true,
                        13
                ),
                createSkill(
                        "sop_knowledge_search",
                        "本机排障知识库检索（RAG）",
                        "SYSTEM",
                        "从通用运维排障 SOP 知识库中检索与当前异常现象匹配的根因模式与标准处置步骤。",
                        "RAG_SOP",
                        "{\"query\":\"\",\"topK\":2}",
                        "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\",\"description\":\"异常现象或错误关键词\"},\"topK\":{\"type\":\"integer\",\"default\":2}}}",
                        "仅检索通用领域排障规范，为异常处置提供可靠依据。",
                        "SAFE",
                        true,
                        14
                )
        );
        for (SkillDefinition s : defaults) {
            if (!skillRepository.existsBySkillKey(s.getSkillKey())) {
                skillRepository.save(s);
            }
        }
    }

    private SkillDefinition createSkill(
            String key, String name, String category, String desc,
            String execType, String configJson, String inputSchemaJson,
            String promptHint, String riskLevel, boolean builtin, int sortOrder
    ) {
        SkillDefinition s = new SkillDefinition();
        s.setSkillKey(key);
        s.setName(name);
        s.setCategory(category);
        s.setDescription(desc);
        s.setExecutionType(execType);
        s.setConfigJson(configJson);
        s.setInputSchemaJson(inputSchemaJson);
        s.setPromptHint(promptHint);
        s.setRiskLevel(riskLevel);
        s.setTimeoutMs(5000);
        s.setEnabled(true);
        s.setBuiltin(builtin);
        s.setSortOrder(sortOrder);
        return s;
    }
}
