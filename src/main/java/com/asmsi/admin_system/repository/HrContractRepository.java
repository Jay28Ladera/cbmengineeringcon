package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.HrContract;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;

public interface HrContractRepository extends JpaRepository<HrContract, Long> {
    List<HrContract> findAllByOrderByIdDesc();
    List<HrContract> findByEmployeeIdOrderByIdDesc(Long employeeId);
    Optional<HrContract> findByPublicToken(String token);
}
