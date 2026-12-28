package com.inspection.agent.repository;

import com.inspection.agent.entity.LlmInferLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LlmInferLogRepository extends JpaRepository<LlmInferLog, Long> {
    List<LlmInferLog> findTop100ByOrderByCreatedAtDesc();
    List<LlmInferLog> findByRequestIdOrderByCreatedAtAsc(String requestId);
}
