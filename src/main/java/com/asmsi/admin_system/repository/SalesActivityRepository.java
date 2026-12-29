package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.SalesActivity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;

public interface SalesActivityRepository extends JpaRepository<SalesActivity, Long> {
    List<SalesActivity> findByLeadIdOrderByDoneOnDescIdDesc(Long leadId);
    List<SalesActivity> findByDoneOnBetweenOrderByDoneOnDescIdDesc(LocalDate from, LocalDate to);
}
