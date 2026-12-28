package com.inspection.agent.repository;

import com.inspection.agent.entity.SkillDefinition;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface SkillDefinitionRepository extends JpaRepository<SkillDefinition, Long> {
    List<SkillDefinition> findAllByOrderBySortOrderAscIdAsc();
    List<SkillDefinition> findByEnabledTrueOrderBySortOrderAscIdAsc();
    Optional<SkillDefinition> findBySkillKey(String skillKey);
    boolean existsBySkillKey(String skillKey);
}
