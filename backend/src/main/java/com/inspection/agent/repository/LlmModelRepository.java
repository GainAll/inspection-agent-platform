package com.inspection.agent.repository;

import com.inspection.agent.entity.LlmModel;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface LlmModelRepository extends JpaRepository<LlmModel, Long> {
    Optional<LlmModel> findFirstByIsDefaultTrueAndEnabledTrue();
    Optional<LlmModel> findFirstByEnabledTrueOrderByIdAsc();
}
