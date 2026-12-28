package com.inspection.agent.skill;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Strict read-only command whitelist guard.
 * Prevents arbitrary shell execution, command chaining, redirection, and subshell injection.
 */
@Component
public class WhitelistCommandGuard {

    private static final Set<String> ALLOWED_COMMANDS = Set.of(
            "uptime", "df", "vm_stat", "sw_vers", "uname", "hostname", "whoami", "date", "ps", "sysctl", "ifconfig", "netstat",
            "ls", "cat", "head", "tail", "find", "wc", "pwd", "du"
    );

    private static final Set<String> FORBIDDEN_FIND_FLAGS = Set.of(
            "-exec", "-execdir", "-ok", "-okdir", "-delete", "-fprint", "-fprint0", "-fprintf", "-fls"
    );

    private static final List<String> FORBIDDEN_PATH_TOKENS = List.of(
            "/etc/passwd", "/etc/shadow", "/etc/sudoers", ".ssh", ".gnupg", ".aws", ".kube", "id_rsa", "id_ed25519"
    );

    private static final Pattern FORBIDDEN_CHARS = Pattern.compile("[;|&><`$\\\\\\n\\r]");

    public List<String> validateAndParse(String rawCommand) {
        if (rawCommand == null || rawCommand.isBlank()) {
            throw new IllegalArgumentException("命令不能为空");
        }
        String trimmed = rawCommand.trim();
        if (FORBIDDEN_CHARS.matcher(trimmed).find()) {
            throw new SecurityException("白名单安全拦截：禁止包含管道、重定向、命令拼接或子 Shell 符号（如 | ; & > < ` $）");
        }
        String[] parts = trimmed.split("\\s+");
        String binary = parts[0];
        if (!ALLOWED_COMMANDS.contains(binary)) {
            throw new SecurityException("白名单安全拦截：命令 `" + binary + "` 不在允许的只读巡检白名单内（允许：" + String.join(", ", ALLOWED_COMMANDS) + "）");
        }
        if ("sysctl".equals(binary)) {
            for (int i = 1; i < parts.length; i++) {
                if (parts[i].contains("=") || "-w".equals(parts[i])) {
                    throw new SecurityException("白名单安全拦截：sysctl 仅允许只读查询，禁止写入参数");
                }
            }
        }
        if ("find".equals(binary)) {
            for (int i = 1; i < parts.length; i++) {
                if (FORBIDDEN_FIND_FLAGS.contains(parts[i].toLowerCase())) {
                    throw new SecurityException("白名单安全拦截：find 禁止使用执行/删除参数 `" + parts[i] + "`");
                }
            }
        }
        if ("ifconfig".equals(binary) && parts.length > 2) {
            throw new SecurityException("白名单安全拦截：ifconfig 仅允许只读查看网卡状态");
        }
        for (int i = 1; i < parts.length; i++) {
            String argLower = parts[i].toLowerCase();
            if (argLower.contains("..")) {
                throw new SecurityException("白名单安全拦截：命令参数禁止包含路径穿越符号 `..`");
            }
            for (String token : FORBIDDEN_PATH_TOKENS) {
                if (argLower.contains(token)) {
                    throw new SecurityException("白名单安全拦截：禁止访问敏感系统或凭据路径 `" + parts[i] + "`");
                }
            }
        }
        return List.of(parts);
    }

    public Set<String> getAllowedCommands() {
        return ALLOWED_COMMANDS;
    }
}
