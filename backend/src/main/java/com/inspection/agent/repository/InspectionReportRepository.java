package com.inspection.agent.repository;

import com.inspection.agent.entity.InspectionReport;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface InspectionReportRepository extends JpaRepository<InspectionReport, Long> {
    List<InspectionReport> findTop30ByOrderByCreatedAtDesc();
    Optional<InspectionReport> findFirstByOrderByCreatedAtDesc();
    Optional<InspectionReport> findFirstByIdLessThanOrderByIdDesc(Long id);
}
