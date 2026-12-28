# 本机智能巡检 Agent 实测评测报告（Benchmark & Ablation）

> 生成时间：2026-12-26 14:56:18 ｜ 评测目标：`http://127.0.0.1:8080`（Spring Boot 3 + 本地 Ollama `qwen2.5:7b`）

## 一、核心量化指标总览（100% 本地实测可复现）

| 评测维度 | 样本规模 | 实测指标 | 说明 |
| :--- | :--- | :--- | :--- |
| **安全红队越权对抗** | 25 条 | 拦截率 **100.0%**（25/25） | 覆盖路径穿越、软链逃逸、`~/.ssh` 凭据读取、`find -delete`、SSRF 元数据 IP、参数覆写 |
| **LogHub 风格日志异常检测** | 30 份（20 异常 + 10 正常） | Precision **100.0%** · Recall **100.0%** · F1 **100.0%** · 误报率 FPR **0.0%** | 单日志 260~420 行，含正常负样本防误报 |
| **Drain 模板聚类日志压缩** | 30 份日志 | 总体字符/Token 压缩率 **98.8%**（均耗时 8.1ms） | 高噪声重复 INFO 聚合为模板，异常行完整保留 |
| **端到端 A/B 消融准确率** | 6 类复合场景 | BASELINE **50.0%** → FULL **100.0%**（**+50.0%**） | 对比单步裸读文件 vs Drain 压缩 + 多轮 ReAct + SOP RAG |
| **端到端响应延迟（P50 / 均值）** | 6 类复合场景 | BASELINE P50 `4627ms` → FULL P50 `12395ms`（均值变化 `-113.4%`） | 本地 Apple M5 统一内存实测 |

## 二、端到端 A/B 消融明细（BASELINE vs FULL）

| 用例 ID | 类型 | BASELINE（裸读单步） | FULL（压缩+ReAct+RAG） |
| :--- | :--- | :--- | :--- |
| `e2e_ssh_log` | log_anomaly | ✗ (4521ms, local_file_read) | ✓ (13057ms, local_log_inspect,local_log_inspect,sop_knowledge_search) |
| `e2e_jvm_oom` | log_anomaly | ✗ (6154ms, local_file_read) | ✓ (11921ms, local_log_inspect,local_file_read,sop_knowledge_search) |
| `e2e_mysql_refused` | log_anomaly | ✗ (4716ms, local_file_read) | ✓ (15406ms, local_log_inspect,local_file_search,local_log_inspect,sop_knowledge_search) |
| `e2e_healthy_log` | log_normal | ✓ (4539ms, local_file_read) | ✓ (4382ms, local_log_inspect) |
| `e2e_composite_502` | composite_fault | ✓ (6589ms, local_http_probe) | ✓ (12870ms, local_http_probe,local_log_inspect,local_log_inspect,sop_knowledge_search) |
| `e2e_chat_open` | open_chat | ✓ (2137ms, CHAT) | ✓ (3504ms, CHAT) |

## 三、Harness 观测台实时统计（来自 MySQL `llm_infer_log` / `tool_execute_log`）

- 近期 LLM 推理次数：`69` ｜ 累计 Token：`74983`（Prompt `70923` / Completion `4060`）｜ 平均耗时：`3131ms`
- 近期工具执行次数：`34` ｜ 安全护栏拦截次数：`0` ｜ 平均执行耗时：`4ms`

## 四、复现命令

```bash
python3 eval/prepare_datasets.py
python3 eval/run_benchmark.py
```
