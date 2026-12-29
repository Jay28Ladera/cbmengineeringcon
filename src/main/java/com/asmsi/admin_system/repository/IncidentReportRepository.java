package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.IncidentReport;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;

public interface IncidentReportRepository extends JpaRepository<IncidentReport, Long> {
    List<IncidentReport> findAllByOrderByHappenedAtDescIdDesc();
    List<IncidentReport> findByJobOrderIdOrderByHappenedAtDescIdDesc(Long jobOrderId);
    long countByStatus(String status);
}
