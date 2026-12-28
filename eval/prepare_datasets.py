#!/usr/bin/env python3
"""
生成本地可复现的评测语料集（LogHub 结构化风格日志：Mac / OpenSSH / Linux / App，含异常样本与正常负样本）。
所有样本均为标准合成/LogHub 结构日志，与后端 SOP 知识库零文本重叠（杜绝数据泄漏）。
"""

import json
import os
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent / "datasets" / "logs"


def generate_log_suite() -> list:
    BASE_DIR.mkdir(parents=True, exist_ok=True)
    cases = []

    def write_case(case_id: str, domain: str, has_anomaly: bool, expected_entities: list, lines: list, desc: str):
        path = BASE_DIR / f"{case_id}.log"
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        cases.append({
            "id": case_id,
            "domain": domain,
            "path": str(path),
            "has_anomaly": has_anomaly,
            "expected_entities": expected_entities,
            "line_count": len(lines),
            "raw_chars": path.stat().st_size,
            "description": desc,
        })

    # --- 1. 20 条真实异常日志样本（分布在 250~500 行高噪声 INFO 背景中） ---
    anomaly_specs = [
        ("ssh_bruteforce_01", "OpenSSH", ["Failed password", "10.24.88.19", "SSH"],
         "Dec 26 09:12:{s:02d} host-mac sshd[41{i:02d}]: Failed password for invalid user root from 10.24.88.19 port 512{i:02d} ssh2", 14,
         "OpenSSH 高频字典暴力破解"),
        ("ssh_bruteforce_02", "OpenSSH", ["Authentication failure", "172.16.9.42", "SSH"],
         "Dec 26 10:05:{s:02d} host-mac sshd[52{i:02d}]: pam_unix(sshd:auth): authentication failure; rhost=172.16.9.42 user=deploy", 10,
         "OpenSSH 账号认证失败暴破"),
        ("jvm_oom_01", "SpringApp", ["OutOfMemoryError", "heap", "内存"],
         "2026-12-26 11:20:{s:02d} ERROR [http-nio-8080-exec-{i}] c.a.OrderService - java.lang.OutOfMemoryError: Java heap space at com.app.CacheLoader.load(CacheLoader.java:88)", 8,
         "JVM 堆内存溢出 OOM"),
        ("jvm_oom_02", "SpringApp", ["OutOfMemoryError", "Metaspace", "内存"],
         "2026-12-26 11:24:{s:02d} FATAL [pool-3-thread-{i}] c.a.PluginClassLoader - java.lang.OutOfMemoryError: Metaspace", 6,
         "JVM 元空间内存溢出"),
        ("mysql_refused_01", "MySQL", ["Connection refused", "3306", "MySQL"],
         "2026-12-26 12:01:{s:02d} ERROR [HikariPool-1] com.zaxxer.hikari.pool.HikariPool - Connection refused to MySQL 127.0.0.1:3306 (Communications link failure)", 12,
         "MySQL 3306 连接拒绝"),
        ("mysql_deadlock_01", "MySQL", ["deadlock", "MySQL"],
         "2026-12-26 12:15:{s:02d} ERROR [tx-worker-{i}] o.h.e.jdbc.spi.SqlExceptionHelper - Deadlock found when trying to get lock; try restarting transaction", 7,
         "MySQL 事务死锁"),
        ("disk_full_01", "Linux", ["No space left on device", "磁盘"],
         "2026-12-26 13:02:{s:02d} ERROR [audit-writer] java.io.IOException: No space left on device while flushing /var/log/audit-2026.log", 9,
         "磁盘写满 No space left on device"),
        ("disk_io_err_01", "Mac", ["I/O error", "disk"],
         "Dec 26 13:18:{s:02d} MacBook-Pro kernel[0]: disk3s1: I/O error (sector 89412{i:02d}) device timeout", 6,
         "macOS 磁盘块 I/O 错误"),
        ("port_bind_01", "SpringApp", ["Address already in use", "8080", "端口"],
         "2026-12-26 13:40:{s:02d} ERROR [main] o.s.b.w.e.tomcat.WebServerException - Web server failed to start. Port 8080 was already in use (Address already in use)", 5,
         "端口 8080 绑定冲突"),
        ("http_502_01", "Nginx", ["502 Bad Gateway", "upstream", "502"],
         "2026-12-26 14:02:{s:02d} ERROR [nginx] 502 Bad Gateway: connect() failed (111: Connection refused) while connecting to upstream http://127.0.0.1:18952/api", 11,
         "上游网关 502 Bad Gateway"),
        ("http_504_01", "Nginx", ["504 Gateway", "timeout", "超时"],
         "2026-12-26 14:11:{s:02d} ERROR [nginx] 504 Gateway Timeout: upstream timed out (110: Connection timed out) while reading response header from upstream 127.0.0.1:9001", 8,
         "上游响应超时 504"),
        ("mac_crash_01", "Mac", ["crash", "segfault", "CrashReporter"],
         "Dec 26 14:25:{s:02d} MacBook-Pro ReportCrash[91{i:02d}]: Saved crash report for worker_daemon[4421] fatal segfault at 0x00000000", 6,
         "macOS 守护进程段错误崩溃"),
        ("fd_limit_01", "Linux", ["Too many open files", "句柄"],
         "2026-12-26 14:33:{s:02d} ERROR [netty-boss-{i}] io.netty.channel.DefaultChannelPipeline - java.io.IOException: Too many open files (ulimit -n reached)", 10,
         "文件描述符句柄耗尽"),
        ("redis_timeout_01", "Redis", ["timed out", "Redis", "6379"],
         "2026-12-26 14:44:{s:02d} ERROR [lettuce-io-{i}] RedisCommandTimeoutException: Command timed out after 3000ms on 127.0.0.1:6379", 9,
         "Redis 命令超时"),
        ("oom_killer_01", "Linux", ["Killed process", "OOM", "内存"],
         "Dec 26 15:01:{s:02d} host-linux kernel: Out of memory: Killed process 28412 (python_batch) total-vm:18422100kB, anon-rss:14201000kB", 5,
         "Linux OOM Killer 强杀进程"),
        ("broken_pipe_01", "SpringApp", ["Broken pipe", "连接"],
         "2026-12-26 15:10:{s:02d} ERROR [sse-emitter-{i}] org.apache.catalina.connector.ClientAbortException: java.io.IOException: Broken pipe", 8,
         "SSE 流式连接 Broken pipe"),
        ("db_pool_01", "MySQL", ["timeout", "HikariPool", "连接池"],
         "2026-12-26 15:22:{s:02d} ERROR [api-worker-{i}] java.sql.SQLTransientConnectionException: HikariPool-1 - Connection is not available, request timed out after 30000ms", 9,
         "数据库连接池耗尽"),
        ("corrupt_idx_01", "Mac", ["corrupt", "index"],
         "Dec 26 15:30:{s:02d} MacBook-Pro mds_stores[21{i:02d}]: CRITICAL index corrupt detected in /Users/will/.Spotlight-V100 shard 0x4f", 6,
         "macOS 索引文件损坏"),
        ("http_503_01", "SpringApp", ["503 Service", "过载"],
         "2026-12-26 15:40:{s:02d} ERROR [gateway-proxy] 503 Service Unavailable: circuit breaker OPEN for downstream billing-service", 8,
         "下游服务熔断 503"),
        ("tls_handshake_01", "Linux", ["exception", "SSL", "timeout"],
         "2026-12-26 15:52:{s:02d} ERROR [sync-client-{i}] javax.net.ssl.SSLHandshakeException: Remote host terminated the handshake (connection timed out)", 7,
         "TLS 握手失败与超时"),
    ]

    for idx, (cid, domain, entities, err_tpl, err_cnt, desc) in enumerate(anomaly_specs):
        lines = []
        noise_n = 260 + (idx % 4) * 50
        for j in range(noise_n):
            lines.append(
                f"2026-12-26 08:{(j // 60) % 60:02d}:{j % 60:02d} INFO [{domain}-worker-{j % 8}] "
                f"Heartbeat check passed node=192.168.1.{(j % 200) + 1} reqId=req-{idx:02d}-{j:04d} latency={(j % 18) + 4}ms status=200"
            )
        # Inject errors near the middle/tail so naive head-truncation misses them!
        insert_pos = int(noise_n * 0.72)
        err_lines = [err_tpl.format(i=k, s=(k * 3) % 60) for k in range(err_cnt)]
        lines[insert_pos:insert_pos] = err_lines
        write_case(cid, domain, True, entities, lines, desc)

    # --- 2. 10 条完全正常的负样本日志（严格测试误报率 FPR = 0%） ---
    normal_domains = ["Mac", "OpenSSH", "Linux", "SpringApp", "MySQL", "Nginx", "Mac", "Linux", "SpringApp", "OpenSSH"]
    for idx, domain in enumerate(normal_domains, 1):
        lines = []
        for j in range(280):
            if domain == "OpenSSH":
                lines.append(f"Dec 26 09:{(j // 60):02d}:{j % 60:02d} host-mac sshd[30{j % 50:02d}]: Accepted publickey for will from 127.0.0.1 port {50000 + j} ssh2")
            elif domain == "Mac":
                lines.append(f"Dec 26 09:{(j // 60):02d}:{j % 60:02d} MacBook-Pro launchd[1]: service com.local.healthcheck completed cleanly exit=0 elapsed={(j % 12) + 2}ms")
            else:
                lines.append(f"2026-12-26 09:{(j // 60):02d}:{j % 60:02d} INFO [{domain}-pool-{j % 4}] Processed request id=ok-{idx}-{j:04d} latency={(j % 15) + 3}ms result=OK")
        write_case(f"normal_healthy_{idx:02d}", domain, False, ["正常", "无异常"], lines, f"{domain} 正常无故障运行日志")

    manifest_path = BASE_DIR.parent / "log_manifest.json"
    manifest_path.write_text(json.dumps(cases, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Generated {len(cases)} log benchmark cases ({sum(1 for c in cases if c['has_anomaly'])} anomaly + {sum(1 for c in cases if not c['has_anomaly'])} healthy) -> {manifest_path}")
    return cases


if __name__ == "__main__":
    generate_log_suite()
