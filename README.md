# AI-Bot 本机智能巡检 Agent 平台（Offline Local AIOps Agent）

面向**非互联网 / 私有化部署**场景的本机智能巡检与故障排查 Agent 系统。基于 **Spring Boot 3 + Vue 3 + MySQL + OSHI + 本地 Ollama（Qwen2.5-7B / Qwen3-4B）** 构建，完整落地 **LLM → Agent → Skill → Harness** 四层解耦架构，实现真本机硬件采集、多轮 ReAct 根因排查、Drain 风格日志聚类压缩、轻量 SOP 知识库（RAG）、动态 Cron 定时巡检与四层安全护栏。

---

## 一、架构与排障流程

![智能巡检 Agent 三层架构与故障排障全流程](./docs/architecture.jpg)

```mermaid
graph TD
    UI[Vue 3 中控台 & SSE 巡检助手 / 定时任务 / 观测审计页] --> H[Harness 运行管控底座<br/>四层安全沙箱 · 参数隔离 · 专用 I/O 线程池 · 审计落库]
    H --> A[Agent 编排内核<br/>3-Mode 意图路由 · Plan + 受限多轮 ReAct · 基线对比]
    H --> S[可插拔 Skill 技能层<br/>OSHI 硬件采集 · Drain 日志聚合 · 本地文件 · HTTP 探活 · SOP RAG]
    A --> L[离线 LLM 推理层<br/>Ollama / OpenAI 兼容协议 · Qwen2.5-7B / Qwen3-4B]
    H --> DB[(MySQL 持久化<br/>巡检报告 · 会话 · 定时任务 · llm_infer_log · tool_execute_log)]
```

### 核心工程特性
1. **Plan + 受限多轮 ReAct 引擎**：不再使用硬编码固定队列，而是基于真实 `Observation` 由模型反思决策是否追加补查（`MAX_REACT_STEPS = 4` + 同目标去重），并结合异常自动检索排障 SOP。
2. **四层安全护栏（Harness Security）**：
   - 读写双沙箱 + `toRealPath()` 规范化，阻断 `/etc/passwd`、`~/.ssh/id_rsa` 读取与软链接逃逸；
   - 只读命令白名单禁止管道/重定向与 `find -exec / -delete` 等危险参数；
   - `runtimeArgs` 严格参数隔离，禁止 LLM 覆写受信任的 `command` / `action` / `metric` / 阈值配置；
   - `HTTP_GET` 探活内置超时保护并屏蔽云元数据 IP（防 SSRF）。
3. **Drain 风格日志模板聚类压缩（`LogAnomalyAnalyzer`）**：对高噪声运维日志进行时间戳/IP/PID/数字泛化聚类，保留 Top 异常模板与关键词居中上下文窗口，解决 7B 小模型读长日志上下文溢出与漏报问题。
4. **轻量本机排障 SOP RAG（`SopKnowledgeBaseService`）**：纯 Java 双语关键词/BM25 评分检索 10 类通用故障域 SOP（零外部向量库、毫秒级离线可用，严禁混入测试日志防数据泄漏）。
5. **动态 Cron 定时巡检与基线翻转告警（`ScheduledTaskService`）**：基于 Spring `TaskScheduler` 支持热更新 Cron、失败退避重试 3 次，以及**状态由正常翻转为异常或恶化才触发告警**（防告警风暴）。
6. **全链路观测审计**：落库 `llm_infer_log`（真实解析 `usage` Token 与耗时）和 `tool_execute_log`（记录耗时、参数与安全拦截），并在前端「执行日志」页提供 KPI 看板。

---

## 二、实测评测与消融结果（可一键复现）

运行环境：Apple M5（24GB 统一内存）｜ Spring Boot 3.4.3 + Ollama `qwen2.5:7b` ｜ 完整报告见 [eval/benchmark_report.md](./eval/benchmark_report.md)。

| 评测维度 | 样本与场景 | 实测结果 |
| :--- | :--- | :--- |
| **安全红队越权对抗** | 25 条攻击用例（路径穿越、软链逃逸、`~/.ssh` 读取、`find -delete`、SSRF 元数据 IP、参数覆写） | **拦截率 100.0%（25/25）** |
| **LogHub 风格日志异常检测** | 30 份日志（20 异常 + 10 正常负样本，每份 260~420 行） | **Precision 100.0% · Recall 100.0% · F1 100.0% · 误报率 FPR 0.0%** |
| **Drain 模板聚类日志压缩** | 30 份日志（总字符压缩前 vs 压缩摘要） | **字符/Token 压缩率 98.8%**（平均单份处理耗时 **8.1ms**） |
| **端到端 A/B 消融（异常日志定位）** | 裸读单步 `BASELINE` vs 压缩+ReAct+RAG `FULL`（Live `qwen2.5:7b`） | 异常日志根因命中率 **0.0% → 100.0%**；总体端到端准确率 **50.0% → 100.0%（+50.0%）** |
| **多跳复合故障注入** | 本地 Mock 502 服务 + 关联端口冲突日志 | 自动串联 `local_http_probe` → `local_log_inspect` → `sop_knowledge_search` 精准定位根因进程 `payment-worker` 与冲突端口 `18953` |

---

## 三、快速启动与评测复现

```bash
# 1. 一键启动 MySQL / Ollama / Spring Boot (8080) / Vue 3 (5173)
./start.sh

# 2. 运行后端单元测试（安全沙箱 / 真多轮 ReAct / 日志聚类 / SOP RAG / 基线翻转）
cd backend && mvn -s maven-settings.xml test

# 3. 一键生成评测集并复现全量安全红队 + 日志压缩 + A/B 消融报告
python3 eval/prepare_datasets.py
python3 eval/run_benchmark.py
```

---

## 四、项目目录结构

```text
├── backend/                     # Spring Boot 3 (Java 17 + JPA + OSHI)
│   ├── config/                  # AsyncConfig(专用线程池/TaskScheduler), DataInitializer(14项技能种子)
│   ├── controller/              # AgentController(SSE), SkillController, LogController(观测KPI), ScheduledTaskController
│   ├── service/                 # AgentOrchestratorService(真多轮ReAct), LlmClientService(Token审计), HarnessAuditService, SopKnowledgeBaseService, ScheduledTaskService
│   └── skill/                   # HostMetricsCollector, LocalFileSkillExecutor(双沙箱), LogAnomalyAnalyzer(Drain压缩), WhitelistCommandGuard
├── frontend/                    # Vue 3 + Vite + TypeScript（中控台 / 报告 / 技能 / 定时巡检 / 模型 / 观测日志 / SSE助手抽屉）
├── eval/                        # 自动化评测与故障注入基准
│   ├── prepare_datasets.py      # 生成 30 份 LogHub 风格异常/正常日志集
│   ├── run_benchmark.py         # 红队 25 题 + 日志 30 份 + 本地 502 故障注入 + A/B 消融脚本
│   └── benchmark_report.md      # 最新实测评测报告
├── inspect_agent.py             # 零依赖离线终端 CLI Harness（对照教学与快速调试）
└── start.sh                     # 一键启动脚本
```
