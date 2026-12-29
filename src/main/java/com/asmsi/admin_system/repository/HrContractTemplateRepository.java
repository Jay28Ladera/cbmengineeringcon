package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.HrContractTemplate;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;

public interface HrContractTemplateRepository extends JpaRepository<HrContractTemplate, Long> {
    Optional<HrContractTemplate> findByCode(String code);
}
