package com.inspection.agent.controller;

import com.inspection.agent.dto.SkillExecutionResult;
import com.inspection.agent.entity.SkillDefinition;
import com.inspection.agent.repository.SkillDefinitionRepository;
import com.inspection.agent.skill.SkillExecutorService;
import com.inspection.agent.skill.WhitelistCommandGuard;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/skills")
public class SkillController {

    private final SkillDefinitionRepository skillRepository;
    private final SkillExecutorService skillExecutor;
    private final WhitelistCommandGuard commandGuard;

    public SkillController(
            SkillDefinitionRepository skillRepository,
            SkillExecutorService skillExecutor,
            WhitelistCommandGuard commandGuard
    ) {
        this.skillRepository = skillRepository;
        this.skillExecutor = skillExecutor;
        this.commandGuard = commandGuard;
    }

    @GetMapping
    public List<SkillDefinition> listAll() {
        return skillRepository.findAllByOrderBySortOrderAscIdAsc();
    }

    @GetMapping("/whitelist")
    public Map<String, Object> getWhitelistInfo() {
        return Map.of("allowedCommands", commandGuard.getAllowedCommands());
    }

    @PostMapping
    public SkillDefinition create(@RequestBody SkillDefinition incoming) {
        if (incoming.getSkillKey() == null || incoming.getSkillKey().isBlank()) {
            throw new IllegalArgumentException("Skill 标识（skillKey）不能为空");
        }
        if (skillRepository.existsBySkillKey(incoming.getSkillKey().trim())) {
            throw new IllegalArgumentException("Skill 标识已存在：" + incoming.getSkillKey());
        }
        incoming.setId(null);
        incoming.setSkillKey(incoming.getSkillKey().trim());
        incoming.setBuiltin(false);
        if (incoming.getEnabled() == null) incoming.setEnabled(true);
        if (incoming.getTimeoutMs() == null) incoming.setTimeoutMs(5000);
        if (incoming.getRiskLevel() == null) {
            incoming.setRiskLevel("READONLY_SHELL".equals(incoming.getExecutionType()) ? "READONLY_CMD" : "EXTERNAL_HTTP");
        }
        if (incoming.getSortOrder() == null) incoming.setSortOrder(50);
        return skillRepository.save(incoming);
    }

    @PutMapping("/{id}")
    public SkillDefinition update(@PathVariable Long id, @RequestBody SkillDefinition patch) {
        SkillDefinition existing = skillRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Skill 不存在: " + id));
        if (patch.getName() != null) existing.setName(patch.getName());
        if (patch.getCategory() != null) existing.setCategory(patch.getCategory());
        if (patch.getDescription() != null) existing.setDescription(patch.getDescription());
        if (patch.getConfigJson() != null) existing.setConfigJson(patch.getConfigJson());
        if (patch.getInputSchemaJson() != null) existing.setInputSchemaJson(patch.getInputSchemaJson());
        if (patch.getPromptHint() != null) existing.setPromptHint(patch.getPromptHint());
        if (patch.getTimeoutMs() != null) existing.setTimeoutMs(patch.getTimeoutMs());
        if (patch.getEnabled() != null) existing.setEnabled(patch.getEnabled());
        if (!Boolean.TRUE.equals(existing.getBuiltin()) && patch.getExecutionType() != null) {
            existing.setExecutionType(patch.getExecutionType());
        }
        return skillRepository.save(existing);
    }

    @PatchMapping("/{id}/toggle")
    public SkillDefinition toggle(@PathVariable Long id) {
        SkillDefinition existing = skillRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Skill 不存在: " + id));
        existing.setEnabled(!Boolean.TRUE.equals(existing.getEnabled()));
        return skillRepository.save(existing);
    }

    @PostMapping("/{id}/test")
    public SkillExecutionResult testSkill(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> args) {
        SkillDefinition skill = skillRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Skill 不存在: " + id));
        return skillExecutor.execute(skill, args != null ? args : Map.of());
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        SkillDefinition existing = skillRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Skill 不存在: " + id));
        if (Boolean.TRUE.equals(existing.getBuiltin())) {
            throw new IllegalArgumentException("内置核心巡检 Skill 不允许删除，可通过开关禁用");
        }
        skillRepository.deleteById(id);
        return Map.of("deleted", true, "id", id);
    }
}
