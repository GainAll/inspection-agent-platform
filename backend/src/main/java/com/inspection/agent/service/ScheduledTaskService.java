package com.inspection.agent.service;

import com.inspection.agent.entity.InspectionReport;
import com.inspection.agent.entity.ScheduledTask;
import com.inspection.agent.repository.ScheduledTaskRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * Dynamic Cron Scheduler with hot-reloading, exponential backoff retries (default 3x),
 * and baseline state-flip alerting (prevents alert storms when status stays unchanged).
 */
@Service
public class ScheduledTaskService {

    private static final Logger log = LoggerFactory.getLogger(ScheduledTaskService.class);

    private final ScheduledTaskRepository taskRepository;
    private final AgentOrchestratorService orchestratorService;
    private final TaskScheduler taskScheduler;
    private final Map<Long, ScheduledFuture<?>> activeFutures = new ConcurrentHashMap<>();

    public ScheduledTaskService(
            ScheduledTaskRepository taskRepository,
            AgentOrchestratorService orchestratorService,
            @Qualifier("inspectionTaskScheduler") TaskScheduler taskScheduler
    ) {
        this.taskRepository = taskRepository;
        this.orchestratorService = orchestratorService;
        this.taskScheduler = taskScheduler;
    }

    @PostConstruct
    public void initSchedules() {
        if (taskRepository.count() == 0) {
            ScheduledTask daily = new ScheduledTask();
            daily.setName("每日清晨本机全量巡检");
            daily.setCronExpr("0 30 8 * * ?");
            daily.setEnabled(false); // 默认停用，避免演示时后台突发触发；一键开启即生效
            daily.setMaxRetries(3);
            daily.setLastSummary("尚未运行，点击「立即执行」或启用开关即可按 Cron 自动巡检");
            taskRepository.save(daily);
        }
        for (ScheduledTask task : taskRepository.findByEnabledTrue()) {
            scheduleInMemory(task);
        }
    }

    @PreDestroy
    public void shutdown() {
        activeFutures.values().forEach(f -> f.cancel(false));
        activeFutures.clear();
    }

    public List<ScheduledTask> listAll() {
        return taskRepository.findAllByOrderByIdDesc();
    }

    public ScheduledTask create(ScheduledTask incoming) {
        validateCron(incoming.getCronExpr());
        incoming.setId(null);
        if (incoming.getEnabled() == null) incoming.setEnabled(true);
        if (incoming.getMaxRetries() == null || incoming.getMaxRetries() < 1) incoming.setMaxRetries(3);
        incoming.setAlertCount(0);
        incoming.setRunCount(0);
        ScheduledTask saved = taskRepository.save(incoming);
        if (Boolean.TRUE.equals(saved.getEnabled())) {
            scheduleInMemory(saved);
        }
        return saved;
    }

    public ScheduledTask update(Long id, ScheduledTask patch) {
        ScheduledTask existing = taskRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("定时任务不存在: " + id));
        if (patch.getName() != null && !patch.getName().isBlank()) existing.setName(patch.getName().trim());
        if (patch.getCronExpr() != null && !patch.getCronExpr().isBlank()) {
            validateCron(patch.getCronExpr());
            existing.setCronExpr(patch.getCronExpr().trim());
        }
        if (patch.getModelId() != null) existing.setModelId(patch.getModelId());
        if (patch.getWebhookUrl() != null) existing.setWebhookUrl(patch.getWebhookUrl().trim());
        if (patch.getEnabled() != null) existing.setEnabled(patch.getEnabled());
        if (patch.getMaxRetries() != null && patch.getMaxRetries() >= 1) existing.setMaxRetries(patch.getMaxRetries());

        ScheduledTask saved = taskRepository.save(existing);
        reschedule(saved);
        return saved;
    }

    public ScheduledTask toggle(Long id) {
        ScheduledTask existing = taskRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("定时任务不存在: " + id));
        existing.setEnabled(!Boolean.TRUE.equals(existing.getEnabled()));
        ScheduledTask saved = taskRepository.save(existing);
        reschedule(saved);
        return saved;
    }

    public void delete(Long id) {
        cancelInMemory(id);
        taskRepository.deleteById(id);
    }

    public Map<String, Object> runNow(Long id) {
        ScheduledTask task = taskRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("定时任务不存在: " + id));
        return executeWithRetryAndBaseline(task);
    }

    private void reschedule(ScheduledTask task) {
        cancelInMemory(task.getId());
        if (Boolean.TRUE.equals(task.getEnabled())) {
            scheduleInMemory(task);
        }
    }

    private void scheduleInMemory(ScheduledTask task) {
        cancelInMemory(task.getId());
        try {
            CronTrigger trigger = new CronTrigger(task.getCronExpr());
            ScheduledFuture<?> future = taskScheduler.schedule(() -> {
                taskRepository.findById(task.getId()).ifPresent(this::executeWithRetryAndBaseline);
            }, trigger);
            if (future != null) {
                activeFutures.put(task.getId(), future);
                log.info("Scheduled task [id={}, name={}] with cron [{}]", task.getId(), task.getName(), task.getCronExpr());
            }
        } catch (Exception e) {
            log.error("Failed to schedule task [id={}]: {}", task.getId(), e.getMessage());
        }
    }

    private void cancelInMemory(Long taskId) {
        ScheduledFuture<?> old = activeFutures.remove(taskId);
        if (old != null) {
            old.cancel(false);
        }
    }

    /**
     * Executes scheduled inspection with exponential backoff retry and baseline state-flip alerting.
     */
    private Map<String, Object> executeWithRetryAndBaseline(ScheduledTask task) {
        int maxAttempts = task.getMaxRetries() != null && task.getMaxRetries() > 0 ? task.getMaxRetries() : 3;
        String prevHealth = task.getLastHealthLevel();
        Exception lastErr = null;
        InspectionReport report = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                report = orchestratorService.runScheduledFullInspection(task.getModelId(), task.getName());
                break;
            } catch (Exception e) {
                lastErr = e;
                log.warn("Scheduled task [{}] attempt {}/{} failed: {}", task.getName(), attempt, maxAttempts, e.getMessage());
                if (attempt < maxAttempts) {
                    try {
                        Thread.sleep(500L * attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        task.setLastRunAt(LocalDateTime.now());
        task.setRunCount((task.getRunCount() != null ? task.getRunCount() : 0) + 1);

        boolean alertTriggered = false;
        if (report != null) {
            String currHealth = report.getHealthLevel();
            alertTriggered = isBaselineStateFlipWorse(prevHealth, currHealth);
            task.setLastStatus("SUCCESS");
            task.setLastHealthLevel(currHealth);
            task.setLastReportId(report.getId());
            task.setLastSummary((alertTriggered ? "[基线翻转告警] " : "") + report.getTldrSummary());
            if (alertTriggered) {
                task.setAlertCount((task.getAlertCount() != null ? task.getAlertCount() : 0) + 1);
                pushWebhookIfConfigured(task, report);
            }
        } else {
            task.setLastStatus("FAILED");
            task.setLastSummary("重试 " + maxAttempts + " 次后仍失败：" + (lastErr != null ? lastErr.getMessage() : "未知错误"));
        }
        taskRepository.save(task);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("taskId", task.getId());
        res.put("status", task.getLastStatus());
        res.put("reportId", task.getLastReportId());
        res.put("healthLevel", task.getLastHealthLevel());
        res.put("previousHealthLevel", prevHealth);
        res.put("alertTriggered", alertTriggered);
        res.put("summary", task.getLastSummary());
        return res;
    }

    /**
     * Baseline state-flip detection: only alert when transitioning from HEALTHY/null -> ATTENTION/CRITICAL,
     * or escalating from ATTENTION -> CRITICAL (prevents repeated alert storms).
     */
    public static boolean isBaselineStateFlipWorse(String prevLevel, String currLevel) {
        if (currLevel == null || "HEALTHY".equalsIgnoreCase(currLevel)) {
            return false;
        }
        int prevRank = severityRank(prevLevel);
        int currRank = severityRank(currLevel);
        return currRank > prevRank;
    }

    private static int severityRank(String level) {
        if (level == null || "HEALTHY".equalsIgnoreCase(level)) return 0;
        if ("ATTENTION".equalsIgnoreCase(level)) return 1;
        return 2; // CRITICAL / ERROR
    }

    private void pushWebhookIfConfigured(ScheduledTask task, InspectionReport report) {
        String url = task.getWebhookUrl();
        if (url == null || url.isBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            return;
        }
        try {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(3000);
            factory.setReadTimeout(5000);
            RestClient client = RestClient.builder().requestFactory(factory).build();
            Map<String, Object> payload = Map.of(
                    "msg_type", "text",
                    "content", Map.of("text", String.format(
                            "【AI-Bot 巡检基线告警】任务「%s」状态翻转：%s（健康分 %d/100）\n摘要：%s",
                            task.getName(), report.getHealthLevel(), report.getHealthScore(), report.getTldrSummary()
                    ))
            );
            client.post().uri(url).contentType(MediaType.APPLICATION_JSON).body(payload).retrieve().toBodilessEntity();
        } catch (Exception e) {
            log.warn("Webhook push failed for task [{}]: {}", task.getName(), e.getMessage());
        }
    }

    private void validateCron(String cron) {
        if (cron == null || cron.isBlank() || !CronExpression.isValidExpression(cron.trim())) {
            throw new IllegalArgumentException("无效的 Spring 6位 Cron 表达式（例如：0 30 8 * * ? 表示每天 08:30）：" + cron);
        }
    }
}
