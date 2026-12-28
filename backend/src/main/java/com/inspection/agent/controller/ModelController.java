package com.inspection.agent.controller;

import com.inspection.agent.entity.LlmModel;
import com.inspection.agent.repository.LlmModelRepository;
import com.inspection.agent.service.LlmClientService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/models")
public class ModelController {

    private final LlmModelRepository modelRepository;
    private final LlmClientService llmClientService;

    public ModelController(LlmModelRepository modelRepository, LlmClientService llmClientService) {
        this.modelRepository = modelRepository;
        this.llmClientService = llmClientService;
    }

    @GetMapping
    public List<LlmModel> listAll() {
        return modelRepository.findAll().stream()
                .map(this::maskKeyForView)
                .toList();
    }

    @PostMapping
    public LlmModel create(@RequestBody LlmModel model) {
        if (model.getName() == null || model.getName().isBlank()) {
            throw new IllegalArgumentException("模型名称不能为空");
        }
        model.setId(null);
        if (model.getEnabled() == null) model.setEnabled(true);
        if (model.getIsDefault() == null) model.setIsDefault(false);
        if (Boolean.TRUE.equals(model.getIsDefault())) {
            clearDefaultFlag();
        }
        return maskKeyForView(modelRepository.save(model));
    }

    @PutMapping("/{id}")
    public LlmModel update(@PathVariable Long id, @RequestBody LlmModel patch) {
        LlmModel existing = modelRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("模型不存在: " + id));
        if (patch.getName() != null) existing.setName(patch.getName());
        if (patch.getProvider() != null) existing.setProvider(patch.getProvider());
        if (patch.getBaseUrl() != null) existing.setBaseUrl(patch.getBaseUrl());
        if (patch.getModelName() != null) existing.setModelName(patch.getModelName());
        if (patch.getTemperature() != null) existing.setTemperature(patch.getTemperature());
        if (patch.getMaxTokens() != null) existing.setMaxTokens(patch.getMaxTokens());
        if (patch.getTimeoutSeconds() != null) existing.setTimeoutSeconds(patch.getTimeoutSeconds());
        if (patch.getDescription() != null) existing.setDescription(patch.getDescription());
        if (patch.getEnabled() != null) existing.setEnabled(patch.getEnabled());

        // Only overwrite API key if user provided a non-masked value
        if (patch.getApiKey() != null && !patch.getApiKey().contains("****")) {
            existing.setApiKey(patch.getApiKey().trim());
        }
        if (Boolean.TRUE.equals(patch.getIsDefault())) {
            clearDefaultFlag();
            existing.setIsDefault(true);
            existing.setEnabled(true);
        }
        return maskKeyForView(modelRepository.save(existing));
    }

    @PostMapping("/{id}/default")
    public LlmModel setDefault(@PathVariable Long id) {
        LlmModel target = modelRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("模型不存在: " + id));
        clearDefaultFlag();
        target.setIsDefault(true);
        target.setEnabled(true);
        return maskKeyForView(modelRepository.save(target));
    }

    @PostMapping("/{id}/test")
    public Map<String, Object> testConnection(@PathVariable Long id) {
        LlmModel model = modelRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("模型不存在: " + id));
        return llmClientService.testConnection(model);
    }

    @PostMapping("/ollama/sync")
    public Map<String, Object> syncLocalOllama(@RequestBody(required = false) Map<String, Object> body) {
        String host = body != null && body.get("host") != null ? String.valueOf(body.get("host")) : "http://127.0.0.1:11434";
        List<Map<String, Object>> discovered = llmClientService.discoverOllamaModels(host);
        String baseUrl = host.replaceAll("/+$", "") + "/v1";

        List<LlmModel> existingAll = modelRepository.findAll();
        int added = 0;
        int updated = 0;
        LlmModel preferred = null;

        for (Map<String, Object> item : discovered) {
            String modelTag = String.valueOf(item.get("name"));
            Object sizeGb = item.get("sizeGb");
            Optional<LlmModel> match = existingAll.stream()
                    .filter(m -> "OLLAMA".equalsIgnoreCase(m.getProvider()) && modelTag.equalsIgnoreCase(m.getModelName()))
                    .findFirst();

            if (match.isPresent()) {
                LlmModel m = match.get();
                m.setBaseUrl(baseUrl);
                m.setEnabled(true);
                m.setDescription("本机 Ollama 离线模型（" + sizeGb + " GB）");
                modelRepository.save(m);
                updated++;
                if (modelTag.startsWith("qwen2.5")) preferred = m;
            } else {
                LlmModel m = new LlmModel();
                m.setName("Ollama · " + modelTag);
                m.setProvider("OLLAMA");
                m.setBaseUrl(baseUrl);
                m.setApiKey("ollama");
                m.setModelName(modelTag);
                m.setTemperature(0.3);
                m.setMaxTokens(2048);
                m.setTimeoutSeconds(60);
                m.setEnabled(true);
                m.setIsDefault(false);
                m.setDescription("本机 Ollama 离线模型（" + sizeGb + " GB）");
                LlmModel saved = modelRepository.save(m);
                added++;
                if (modelTag.startsWith("qwen2.5")) preferred = saved;
            }
        }

        // If preferred qwen2.5 exists and requested or no real LLM is default yet, promote it
        boolean setDefault = body != null && Boolean.TRUE.equals(body.get("setDefault"));
        if (preferred != null && setDefault) {
            clearDefaultFlag();
            preferred.setIsDefault(true);
            modelRepository.save(preferred);
        }

        Map<String, Object> res = new java.util.LinkedHashMap<>();
        res.put("ok", true);
        res.put("discoveredCount", discovered.size());
        res.put("added", added);
        res.put("updated", updated);
        res.put("models", discovered);
        res.put("message", discovered.isEmpty()
                ? "已连接本机 Ollama，但尚未拉取任何模型（可运行 ollama pull qwen2.5:7b）"
                : "发现 " + discovered.size() + " 个本机 Ollama 模型（新增 " + added + "，更新 " + updated + "）");
        return res;
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        LlmModel target = modelRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("模型不存在: " + id));
        if ("BUILTIN_RULE".equalsIgnoreCase(target.getProvider())) {
            throw new IllegalArgumentException("内置巡检推理引擎为系统兜底模型，不允许删除");
        }
        modelRepository.deleteById(id);
        return Map.of("deleted", true, "id", id);
    }

    private void clearDefaultFlag() {
        List<LlmModel> all = modelRepository.findAll();
        for (LlmModel m : all) {
            if (Boolean.TRUE.equals(m.getIsDefault())) {
                m.setIsDefault(false);
                modelRepository.save(m);
            }
        }
    }

    private LlmModel maskKeyForView(LlmModel src) {
        LlmModel copy = new LlmModel();
        copy.setId(src.getId());
        copy.setName(src.getName());
        copy.setProvider(src.getProvider());
        copy.setBaseUrl(src.getBaseUrl());
        copy.setModelName(src.getModelName());
        copy.setTemperature(src.getTemperature());
        copy.setMaxTokens(src.getMaxTokens());
        copy.setTimeoutSeconds(src.getTimeoutSeconds());
        copy.setEnabled(src.getEnabled());
        copy.setIsDefault(src.getIsDefault());
        copy.setDescription(src.getDescription());
        copy.setCreatedAt(src.getCreatedAt());
        copy.setUpdatedAt(src.getUpdatedAt());
        String key = src.getApiKey();
        if (key != null && key.length() > 8) {
            copy.setApiKey(key.substring(0, 4) + "****" + key.substring(key.length() - 4));
        } else if (key != null && !key.isBlank()) {
            copy.setApiKey("****");
        } else {
            copy.setApiKey("");
        }
        return copy;
    }
}
