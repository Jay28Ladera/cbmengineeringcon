package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.SalesReport;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;

public interface SalesReportRepository extends JpaRepository<SalesReport, Long> {
    List<SalesReport> findByPeriodAndStartsOnOrderByByNameAsc(String period, LocalDate startsOn);
    Optional<SalesReport> findByPeriodAndStartsOnAndById(String period, LocalDate startsOn, Long byId);
}
