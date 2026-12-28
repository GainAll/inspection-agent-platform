package com.inspection.agent.repository;

import com.inspection.agent.entity.ToolExecuteLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ToolExecuteLogRepository extends JpaRepository<ToolExecuteLog, Long> {
    List<ToolExecuteLog> findTop100ByOrderByCreatedAtDesc();
    List<ToolExecuteLog> findByRequestIdOrderByCreatedAtAsc(String requestId);
    long countByStatus(String status);
}
