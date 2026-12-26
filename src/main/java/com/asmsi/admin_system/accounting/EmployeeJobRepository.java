package com.asmsi.admin_system.accounting;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface EmployeeJobRepository extends JpaRepository<EmployeeJob, Long> {
    List<EmployeeJob> findByJobOrderId(Long jobOrderId);
}
