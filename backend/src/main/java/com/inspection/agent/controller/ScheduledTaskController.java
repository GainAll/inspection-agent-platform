package com.inspection.agent.controller;

import com.inspection.agent.entity.ScheduledTask;
import com.inspection.agent.service.ScheduledTaskService;
import com.inspection.agent.service.SopKnowledgeBaseService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tasks")
public class ScheduledTaskController {

    private final ScheduledTaskService taskService;
    private final SopKnowledgeBaseService sopService;

    public ScheduledTaskController(ScheduledTaskService taskService, SopKnowledgeBaseService sopService) {
        this.taskService = taskService;
        this.sopService = sopService;
    }

    @GetMapping
    public List<ScheduledTask> listAll() {
        return taskService.listAll();
    }

    @PostMapping
    public ScheduledTask create(@RequestBody ScheduledTask task) {
        return taskService.create(task);
    }

    @PutMapping("/{id}")
    public ScheduledTask update(@PathVariable Long id, @RequestBody ScheduledTask patch) {
        return taskService.update(id, patch);
    }

    @PatchMapping("/{id}/toggle")
    public ScheduledTask toggle(@PathVariable Long id) {
        return taskService.toggle(id);
    }

    @PostMapping("/{id}/run")
    public Map<String, Object> runNow(@PathVariable Long id) {
        return taskService.runNow(id);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        taskService.delete(id);
        return Map.of("deleted", true, "id", id);
    }

    @GetMapping("/sop")
    public List<SopKnowledgeBaseService.SopEntry> listSops() {
        return sopService.listAll();
    }
}
