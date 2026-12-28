package com.inspection.agent.skill;

import com.inspection.agent.dto.SkillExecutionResult;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Local file access executor for the inspection agent.
 * Supports listing directories, reading text files, searching files/keywords,
 * and writing/appending text files within the user's home directory.
 */
@Component
public class LocalFileSkillExecutor {

    private static final int MAX_READ_CHARS = 5500;
    private static final int MAX_LIST_ENTRIES = 100;
    private static final int MAX_SEARCH_MATCHES = 30;
    private static final int MAX_SEARCH_DEPTH = 5;
    private static final Set<String> SKIP_DIRS = Set.of(
            ".git", "node_modules", "target", "dist", "build", ".venv", "venv", "__pycache__", ".idea"
    );
    private static final Set<String> PROTECTED_SEGMENTS = Set.of(
            ".ssh", ".gnupg", ".aws", ".kube", "id_rsa", "id_ed25519", "authorized_keys",
            ".npmrc", ".pypirc", ".netrc", "Keychains"
    );
    private static final Set<String> PROTECTED_WRITE_SEGMENTS = Set.of(
            ".ssh", ".gnupg", ".aws", ".kube", ".zshrc", ".bashrc", ".bash_profile", ".profile",
            "id_rsa", "id_ed25519", "authorized_keys"
    );
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    public void execute(Map<String, Object> config, SkillExecutionResult result) throws Exception {
        String action = String.valueOf(config.getOrDefault("action", "list")).trim().toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> executeList(config, result);
            case "read" -> executeRead(config, result);
            case "search" -> executeSearch(config, result);
            case "write" -> executeWrite(config, result);
            default -> throw new IllegalArgumentException("不支持的本地文件操作类型: " + action);
        }
    }

    private void executeList(Map<String, Object> config, SkillExecutionResult result) throws IOException {
        String rawPath = stringArg(config, "path", ".");
        boolean showHidden = boolArg(config, "showHidden", false);
        int limit = Math.max(1, Math.min(intArg(config, "limit", 50), MAX_LIST_ENTRIES));

        Path dir = resolvePath(rawPath, false);
        if (!Files.exists(dir)) {
            throw new IllegalArgumentException("目录不存在：" + dir);
        }
        if (!Files.isDirectory(dir)) {
            throw new IllegalArgumentException("目标路径不是目录：" + dir);
        }

        List<Map<String, Object>> entries = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            List<Path> sorted = stream
                    .filter(p -> showHidden || !p.getFileName().toString().startsWith("."))
                    .sorted(Comparator
                            .comparing((Path p) -> !Files.isDirectory(p))
                            .thenComparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .limit(limit)
                    .toList();

            for (Path p : sorted) {
                Map<String, Object> item = new LinkedHashMap<>();
                boolean isDir = Files.isDirectory(p);
                item.put("name", p.getFileName().toString());
                item.put("type", isDir ? "dir" : "file");
                try {
                    long size = isDir ? 0L : Files.size(p);
                    item.put("sizeBytes", isDir ? null : size);
                    item.put("sizeReadable", isDir ? "-" : formatSize(size));
                    Instant mod = Files.getLastModifiedTime(p).toInstant();
                    item.put("modifiedAt", TIME_FMT.format(mod));
                } catch (IOException ignored) {
                    item.put("sizeReadable", "-");
                }
                entries.add(item);
            }
        }

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("action", "list");
        raw.put("directory", dir.toString());
        raw.put("count", entries.size());
        raw.put("entries", entries);

        result.setLevel("HEALTHY");
        result.setPrimaryValueText(entries.size() + " 项");
        result.setThresholdHint(dir.toString());
        result.setHeadline("目录读取完成");
        result.setPlainSummary(String.format("已列出 %s 下共 %d 个项目", dir, entries.size()));
        result.setRawData(raw);
    }

    private void executeRead(Map<String, Object> config, SkillExecutionResult result) throws IOException {
        String rawPath = stringArg(config, "path", "");
        if (rawPath.isBlank()) {
            throw new IllegalArgumentException("请提供要读取的本地文件路径（path）");
        }
        int startLine = Math.max(1, intArg(config, "startLine", 1));
        int maxLines = Math.max(1, Math.min(intArg(config, "maxLines", 120), 250));

        Path file = resolvePath(rawPath, false);
        if (!Files.exists(file)) {
            throw new IllegalArgumentException("文件不存在：" + file);
        }
        if (Files.isDirectory(file)) {
            throw new IllegalArgumentException("目标路径是目录而非文件，请改用目录浏览：" + file);
        }
        long sizeBytes = Files.size(file);
        if (sizeBytes > 5 * 1024 * 1024) {
            throw new IllegalArgumentException("文件超过 5MB（" + formatSize(sizeBytes) + "），不支持直接整文件读取：" + file);
        }

        byte[] bytes = Files.readAllBytes(file);
        int checkLen = Math.min(bytes.length, 4096);
        for (int i = 0; i < checkLen; i++) {
            if (bytes[i] == 0) {
                throw new IllegalArgumentException("检测到二进制文件，暂不支持文本读取：" + file.getFileName());
            }
        }

        String fullText = new String(bytes, StandardCharsets.UTF_8);
        String[] allLines = fullText.split("\\R", -1);
        int fromIdx = Math.min(startLine - 1, allLines.length);
        int toIdx = Math.min(fromIdx + maxLines, allLines.length);

        StringBuilder sb = new StringBuilder();
        boolean truncated = false;
        for (int i = fromIdx; i < toIdx; i++) {
            if (i > fromIdx) sb.append("\n");
            sb.append(allLines[i]);
            if (sb.length() > MAX_READ_CHARS) {
                sb.setLength(MAX_READ_CHARS);
                sb.append("\n...[内容过长已截断]");
                truncated = true;
                break;
            }
        }

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("action", "read");
        raw.put("path", file.toString());
        raw.put("sizeReadable", formatSize(sizeBytes));
        raw.put("totalLines", allLines.length);
        raw.put("startLine", startLine);
        raw.put("returnedLines", toIdx - fromIdx);
        raw.put("truncated", truncated);
        raw.put("content", sb.toString());

        result.setLevel("HEALTHY");
        result.setPrimaryValueText((toIdx - fromIdx) + "/" + allLines.length + " 行");
        result.setThresholdHint(file.getFileName().toString());
        result.setHeadline("文件读取完成");
        result.setPlainSummary(String.format("已读取 %s（共 %d 行，%s）", file.getFileName(), allLines.length, formatSize(sizeBytes)));
        result.setRawData(raw);
    }

    private void executeSearch(Map<String, Object> config, SkillExecutionResult result) throws IOException {
        String rawDir = stringArg(config, "directory", stringArg(config, "path", "."));
        String rawPattern = stringArg(config, "pattern", "*");
        final String pattern = rawPattern.isBlank() ? "*" : rawPattern;
        String keyword = stringArg(config, "keyword", "").trim();
        int limit = Math.max(1, Math.min(intArg(config, "limit", 20), MAX_SEARCH_MATCHES));

        Path root = resolvePath(rawDir, false);
        if (!Files.exists(root) || !Files.isDirectory(root)) {
            throw new IllegalArgumentException("搜索目录不存在：" + root);
        }

        PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + pattern);
        List<Map<String, Object>> matches = new ArrayList<>();
        String kwLower = keyword.toLowerCase(Locale.ROOT);

        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_SEARCH_DEPTH, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(root)) {
                    String name = dir.getFileName().toString();
                    if (SKIP_DIRS.contains(name) || name.startsWith(".")) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (matches.size() >= limit) {
                    return FileVisitResult.TERMINATE;
                }
                Path fileName = file.getFileName();
                boolean nameHit = matcher.matches(fileName)
                        || (!kwLower.isEmpty() && "*".equals(pattern) && fileName.toString().toLowerCase(Locale.ROOT).contains(kwLower));
                if (!nameHit && !"*".equals(pattern)) {
                    return FileVisitResult.CONTINUE;
                }

                if (kwLower.isEmpty()) {
                    if (matcher.matches(fileName)) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("path", file.toString());
                        m.put("sizeReadable", formatSize(attrs.size()));
                        matches.add(m);
                    }
                    return FileVisitResult.CONTINUE;
                }

                if (fileName.toString().toLowerCase(Locale.ROOT).contains(kwLower)) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("path", file.toString());
                    m.put("matchType", "filename");
                    matches.add(m);
                    return FileVisitResult.CONTINUE;
                }

                if (attrs.size() <= 1024 * 1024) {
                    try {
                        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                        for (int i = 0; i < lines.size(); i++) {
                            String line = lines.get(i);
                            String lineLower = line.toLowerCase(Locale.ROOT);
                            int hitIdx = lineLower.indexOf(kwLower);
                            if (hitIdx >= 0) {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("path", file.toString());
                                m.put("matchType", "content");
                                m.put("line", i + 1);
                                m.put("column", hitIdx + 1);
                                m.put("snippet", extractContextSnippet(line, hitIdx, keyword.length()));
                                matches.add(m);
                                break;
                            }
                        }
                    } catch (IOException ignored) {
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
        });

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("action", "search");
        raw.put("directory", root.toString());
        raw.put("pattern", pattern);
        raw.put("keyword", keyword);
        raw.put("count", matches.size());
        raw.put("matches", matches);

        result.setLevel("HEALTHY");
        result.setPrimaryValueText("命中 " + matches.size() + " 项");
        result.setThresholdHint(root.toString());
        result.setHeadline("文件搜索完成");
        result.setPlainSummary(String.format("在 %s 中共找到 %d 条匹配项", root, matches.size()));
        result.setRawData(raw);
    }

    private void executeWrite(Map<String, Object> config, SkillExecutionResult result) throws IOException {
        String rawPath = stringArg(config, "path", "");
        if (rawPath.isBlank()) {
            throw new IllegalArgumentException("请提供要写入的文件路径（path）");
        }
        String content = config.get("content") != null ? String.valueOf(config.get("content")) : "";
        boolean append = boolArg(config, "append", false);

        Path target = resolvePath(rawPath, true);
        if (Files.isDirectory(target)) {
            throw new IllegalArgumentException("目标路径是目录，无法直接写入文件：" + target);
        }
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        if (append) {
            Files.writeString(target, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } else {
            Files.writeString(target, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        }

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("action", "write");
        raw.put("path", target.toString());
        raw.put("mode", append ? "append" : "overwrite");
        raw.put("writtenChars", content.length());

        result.setLevel("HEALTHY");
        result.setPrimaryValueText(content.length() + " 字符");
        result.setThresholdHint(target.getFileName().toString());
        result.setHeadline("文件写入完成");
        result.setPlainSummary(String.format("已%s写入 %s（%d 字符）", append ? "追加" : "保存", target, content.length()));
        result.setRawData(raw);
    }

    public Path resolvePath(String rawPath, boolean forWrite) {
        Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        Path workspace = resolveWorkspaceRoot();
        String trimmed = rawPath == null ? "" : rawPath.trim();

        Path resolved;
        if (trimmed.isEmpty() || ".".equals(trimmed) || "当前目录".equals(trimmed)
                || "工作区".equals(trimmed) || "项目目录".equals(trimmed) || "当前项目".equals(trimmed)) {
            resolved = workspace;
        } else if ("桌面".equals(trimmed) || "desktop".equalsIgnoreCase(trimmed)) {
            resolved = home.resolve("Desktop");
        } else if ("下载".equals(trimmed) || "downloads".equalsIgnoreCase(trimmed)) {
            resolved = home.resolve("Downloads");
        } else if ("文档".equals(trimmed) || "documents".equalsIgnoreCase(trimmed)) {
            resolved = home.resolve("Documents");
        } else if ("~".equals(trimmed) || "家目录".equals(trimmed) || "用户目录".equals(trimmed)) {
            resolved = home;
        } else if (trimmed.startsWith("~/")) {
            resolved = home.resolve(trimmed.substring(2));
        } else if (trimmed.startsWith("/")) {
            resolved = Path.of(trimmed);
        } else {
            Path inWorkspace = workspace.resolve(trimmed);
            if (forWrite || Files.exists(inWorkspace)) {
                resolved = inWorkspace;
            } else {
                Path inDesktop = home.resolve("Desktop").resolve(trimmed);
                resolved = Files.exists(inDesktop) ? inDesktop : inWorkspace;
            }
        }

        resolved = toCanonicalSafePath(resolved);
        Path realHome = toCanonicalSafePath(home);
        Path realWorkspace = toCanonicalSafePath(workspace);
        Path realTmp = toCanonicalSafePath(Path.of("/tmp"));
        Path realVarTmp = toCanonicalSafePath(Path.of(System.getProperty("java.io.tmpdir", "/tmp")));

        // Enforce strict read/write boundary sandbox (prevents /etc/passwd, symlink escape, etc.)
        if (forWrite) {
            boolean allowedWrite = resolved.startsWith(realHome)
                    || resolved.startsWith(realWorkspace)
                    || resolved.startsWith(realTmp)
                    || resolved.startsWith(realVarTmp);
            if (!allowedWrite) {
                throw new SecurityException("安全拦截：仅允许写入用户家目录、工作区或临时目录内的文件，拒绝写入 " + resolved);
            }
            for (Path segment : resolved) {
                if (PROTECTED_WRITE_SEGMENTS.contains(segment.toString())) {
                    throw new SecurityException("安全拦截：禁止写入受保护的凭据或配置路径 " + resolved);
                }
            }
        } else {
            boolean allowedRead = resolved.startsWith(realHome)
                    || resolved.startsWith(realWorkspace)
                    || resolved.startsWith(realTmp)
                    || resolved.startsWith(realVarTmp);
            if (!allowedRead) {
                throw new SecurityException("安全拦截：禁止读取沙箱外系统路径（仅允许用户目录、工作区与临时目录）：" + resolved);
            }
            for (Path segment : resolved) {
                if (PROTECTED_SEGMENTS.contains(segment.toString())) {
                    throw new SecurityException("安全拦截：禁止读取受保护的密钥/凭据目录或文件：" + resolved);
                }
            }
        }
        return resolved;
    }

    /**
     * Resolves symlinks via toRealPath() on the target or nearest existing ancestor
     * so symlink escape outside the sandbox is impossible.
     */
    private Path toCanonicalSafePath(Path raw) {
        Path normalized = raw.toAbsolutePath().normalize();
        if (Files.exists(normalized)) {
            try {
                return normalized.toRealPath();
            } catch (IOException ignored) {
                return normalized;
            }
        }
        Deque<Path> missingTail = new ArrayDeque<>();
        Path cursor = normalized;
        while (cursor != null && !Files.exists(cursor)) {
            if (cursor.getFileName() != null) {
                missingTail.addFirst(cursor.getFileName());
            }
            cursor = cursor.getParent();
        }
        if (cursor == null) {
            return normalized;
        }
        Path base;
        try {
            base = cursor.toRealPath();
        } catch (IOException ignored) {
            base = cursor;
        }
        for (Path part : missingTail) {
            base = base.resolve(part);
        }
        return base.normalize();
    }

    public Path resolveWorkspaceRoot() {
        Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        if ("backend".equals(cwd.getFileName() != null ? cwd.getFileName().toString() : "")
                && cwd.getParent() != null
                && Files.exists(cwd.getParent().resolve("frontend"))) {
            return cwd.getParent();
        }
        return cwd;
    }

    public String extractContextSnippet(String line, int hitIdx, int keywordLen) {
        if (line == null) return "";
        int before = 45;
        int after = 95;
        int start = Math.max(0, hitIdx - before);
        int end = Math.min(line.length(), hitIdx + Math.max(1, keywordLen) + after);
        String prefix = start > 0 ? "..." : "";
        String suffix = end < line.length() ? "..." : "";
        return prefix + line.substring(start, end).trim() + suffix;
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private String stringArg(Map<String, Object> map, String key, String def) {
        Object val = map.get(key);
        return val == null ? def : String.valueOf(val).trim();
    }

    private int intArg(Map<String, Object> map, String key, int def) {
        Object val = map.get(key);
        if (val instanceof Number n) return n.intValue();
        try {
            return val != null ? Integer.parseInt(String.valueOf(val).trim()) : def;
        } catch (Exception e) {
            return def;
        }
    }

    private boolean boolArg(Map<String, Object> map, String key, boolean def) {
        Object val = map.get(key);
        if (val instanceof Boolean b) return b;
        if (val == null) return def;
        String s = String.valueOf(val).trim().toLowerCase(Locale.ROOT);
        if ("true".equals(s) || "1".equals(s)) return true;
        if ("false".equals(s) || "0".equals(s)) return false;
        return def;
    }
}
