package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.SalesLead;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;

public interface SalesLeadRepository extends JpaRepository<SalesLead, Long> {
    List<SalesLead> findAllByOrderByIdDesc();
    List<SalesLead> findByInquiryId(Long inquiryId);
}
