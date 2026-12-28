package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.JobStaff;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface JobStaffRepository extends JpaRepository<JobStaff, Long> {
    List<JobStaff> findByJobOrderId(Long jobOrderId);
    List<JobStaff> findByEmployeeId(Long employeeId);
    Optional<JobStaff> findByJobOrderIdAndEmployeeId(Long jobOrderId, Long employeeId);
}
