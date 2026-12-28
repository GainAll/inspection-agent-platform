package com.inspection.agent.repository;

import com.inspection.agent.entity.ScheduledTask;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ScheduledTaskRepository extends JpaRepository<ScheduledTask, Long> {
    List<ScheduledTask> findAllByOrderByIdDesc();
    List<ScheduledTask> findByEnabledTrue();
}
