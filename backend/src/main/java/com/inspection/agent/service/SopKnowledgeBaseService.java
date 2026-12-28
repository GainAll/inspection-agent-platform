package com.inspection.agent.service;

import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Lightweight Local Ops Troubleshooting SOP Knowledge Base (BM25 + Bilingual Token Scoring).
 * Contains ONLY domain-general operational SOPs (strictly zero test/LogHub verbatim lines to prevent data leakage).
 */
@Service
public class SopKnowledgeBaseService {

    public record SopEntry(
            String id,
            String domain,
            String title,
            List<String> keywords,
            String symptoms,
            String rootCausePattern,
            String remediation
    ) {}

    public record SopMatch(SopEntry entry, double score) {}

    private final List<SopEntry> entries = List.of(
            new SopEntry(
                    "SOP-CPU-01", "COMPUTE", "CPU 持续高占用与单核打满排查",
                    List.of("cpu", "处理器", "高负载", "load", "忙等", "死循环", "卡顿", "风扇", "runaway", "worker", "100%"),
                    "CPU 利用率长期高于 75% 或 1 分钟系统负载大于逻辑核心数的 1.2 倍。",
                    "常见根因包括计算密集型脚本死循环、构建编译进程、索引服务（如 Spotlight）或失控后台子进程。",
                    "1. 立即调用高占用进程排行定位 Top CPU 进程及 PID；2. 核对进程命令行确认是否为异常死循环或非预期任务；3. 对异常业务进程限流或按变更流程重启。"
            ),
            new SopEntry(
                    "SOP-MEM-01", "MEMORY", "物理内存紧张与 Swap 抖动排查",
                    List.of("内存", "memory", "ram", "swap", "oom", "outofmemoryerror", "heap", "内存泄漏", "gc", "fullgc"),
                    "物理内存利用率超 80%、可用内存偏低，或 Swap 交换空间快速增长、日志出现 OutOfMemoryError。",
                    "常见根因包括进程内存泄漏、未限制堆上限的 JVM/Python/容器服务，或同时加载过多本地大模型权重。",
                    "1. 通过 Top 内存进程定位最大内存持有者；2. 若为 JVM 进程检查堆内存配置（-Xmx）与 GC 日志；3. 卸载闲置本地模型（ollama stop）或释放闲置容器释放物理页。"
            ),
            new SopEntry(
                    "SOP-DISK-01", "STORAGE", "磁盘容量告急与大文件堆积清理",
                    List.of("磁盘", "硬盘", "disk", "空间", "no space left", "storage", "日志暴涨", "大文件", "清理", "90%"),
                    "主分区磁盘使用率超 85% 或剩余容量低于 15GB，应用报错 No space left on device。",
                    "常见根因包括未轮转的业务/调试日志暴涨、构建产物目录（target/node_modules）、Docker 悬空镜像或临时缓存堆积。",
                    "1. 按目录扫描定位占用最大的子目录与近期暴涨日志文件；2. 启用日志滚动（logrotate/logback maxHistory）；3. 清理过期缓存、构建产物与悬空镜像，保留至少 15% 冗余空间。"
            ),
            new SopEntry(
                    "SOP-HTTP-01", "SERVICE", "本地/上游服务 HTTP 502/503/504 与端口不可达诊断",
                    List.of("502", "503", "504", "bad gateway", "service unavailable", "connection refused", "端口", "探活", "超时", "timeout", "http"),
                    "HTTP 探活返回 502/503/504、Connection refused 或响应超时 >2000ms。",
                    "常见根因包括上游应用进程崩溃退出、监听端口被其他进程占用（Address already in use）、依赖数据库不可达或反向代理配置指向错误端口。",
                    "1. 先检查应用日志确认是否存在启动失败、端口冲突或未捕获异常；2. 核查目标进程是否在运行及对应端口监听状态；3. 修复依赖或释放冲突端口后重新探活验证。"
            ),
            new SopEntry(
                    "SOP-PORT-01", "NETWORK", "端口冲突（Address already in use）定位与处置",
                    List.of("address already in use", "bind failed", "端口冲突", "端口占用", "port", "listen", "bind"),
                    "服务启动失败，日志报错 Address already in use 或 BindException。",
                    "历史遗留旧进程未正常退出仍占用相同 TCP 端口，或两个服务配置了相同监听端口。",
                    "1. 查看报错日志中具体的端口号；2. 检查当前活跃进程列表定位占用端口的旧服务实例；3. 按流程优雅停止旧实例或调整服务端口配置。"
            ),
            new SopEntry(
                    "SOP-SSH-01", "SECURITY", "SSH 暴力破解与非法登录审计处置",
                    List.of("ssh", "sshd", "failed password", "invalid user", "authentication failure", "暴破", "非法登录", "暴力破解", "unauthorized"),
                    "认证日志短时间内高频出现 Failed password、Invalid user 或 Authentication failure 记录。",
                    "外部扫描器或异常内网节点正在对 SSH 端口发起字典暴力破解或账号枚举攻击。",
                    "1. 统计高频来源 IP 与目标用户名；2. 立即在防火墙/安全组封禁异常来源 IP，启用 fail2ban；3. 强制关闭密码登录、仅保留密钥认证并收紧 SSH 访问白名单。"
            ),
            new SopEntry(
                    "SOP-DB-01", "DATABASE", "MySQL/数据库连接拒绝与连接池耗尽排查",
                    List.of("mysql", "jdbc", "database", "数据库", "too many connections", "connection pool", "deadlock", "slow query", "sql"),
                    "应用日志报数据库连接超时、Connection refused、Too many connections 或 Deadlock。",
                    "常见根因包括数据库服务未启动、连接池配置过小且慢查询长期占连接、事务未提交导致锁等待或死锁。",
                    "1. 先核查数据库服务进程及 3306 端口存活；2. 检索错误日志区分连接拒绝、超时还是死锁；3. 优化慢 SQL、补充索引并合理配置连接池最大连接数与超时阈值。"
            ),
            new SopEntry(
                    "SOP-NET-01", "NETWORK", "网卡丢包、高延迟与代理劫持排查",
                    List.of("网络", "网卡", "丢包", "drop", "packet", "dns", "代理", "proxy", "502", "network", "unreachable"),
                    "网络接口错误/丢包数持续上升、内网调用出现异常 502/503 或域名解析超时。",
                    "常见根因包括物理链路/Wi-Fi 波动、宿主机残留 http_proxy 劫持 127.0.0.1 回环请求，或内网环境触发了隐式外网 DNS 探测。",
                    "1. 检查活跃网卡 IP、丢包计数及吞吐状态；2. 排查环境变量确认 127.0.0.1/localhost 已加入 NO_PROXY；3. 离线环境关闭框架隐式联网校验。"
            ),
            new SopEntry(
                    "SOP-SYS-01", "SYSTEM", "系统长时间运行、句柄泄漏与守护进程异常排查",
                    List.of("uptime", "too many open files", "fd", "文件描述符", "crash", "segfault", "daemon", "kernel", "reboot", "运行时长"),
                    "系统连续运行超 30 天、日志报 Too many open files 或系统守护进程反复崩溃重启。",
                    "常见根因包括应用未关闭文件/Socket 句柄导致 FD 耗尽、内核缓存碎片累积或系统后台服务版本冲突。",
                    "1. 检索日志定位报错的进程名与错误栈；2. 核查对应进程资源与句柄使用情况；3. 修复资源释放逻辑，必要时在维护窗口内重启宿主机。"
            ),
            new SopEntry(
                    "SOP-LOG-01", "LOG", "日志健康基线判定规范（防误报）",
                    List.of("日志", "log", "正常", "info", "healthy", "无异常", "audit", "基线"),
                    "扫描日志中仅包含常规 INFO 启动、心跳或正常业务完成记录，无 ERROR/FATAL/告警特征。",
                    "属于系统正常运行态，不应将普通信息日志误判为故障。",
                    "明确告知用户日志检查通过、未发现异常错误，无需采取修复动作。"
            )
    );

    public List<SopMatch> retrieve(String query, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String qLower = query.toLowerCase(Locale.ROOT);
        Set<String> queryTokens = tokenize(qLower);

        List<SopMatch> scored = new ArrayList<>();
        for (SopEntry entry : entries) {
            double score = 0.0;
            for (String kw : entry.keywords()) {
                String k = kw.toLowerCase(Locale.ROOT);
                if (qLower.contains(k)) {
                    score += (k.length() >= 4 ? 3.0 : 2.0);
                }
            }
            String corpus = (entry.title() + " " + entry.symptoms() + " " + entry.rootCausePattern()).toLowerCase(Locale.ROOT);
            for (String token : queryTokens) {
                if (token.length() >= 2 && corpus.contains(token)) {
                    score += 0.6;
                }
            }
            if (score > 0.0) {
                scored.add(new SopMatch(entry, Math.round(score * 10.0) / 10.0));
            }
        }
        scored.sort(Comparator.comparingDouble(SopMatch::score).reversed());
        return scored.stream().limit(Math.max(1, topK)).toList();
    }

    public List<SopEntry> listAll() {
        return entries;
    }

    private Set<String> tokenize(String text) {
        Set<String> tokens = new HashSet<>();
        for (String part : text.split("[^a-z0-9\\u4e00-\\u9fa5]+")) {
            if (!part.isBlank()) {
                tokens.add(part);
            }
        }
        return tokens;
    }
}
