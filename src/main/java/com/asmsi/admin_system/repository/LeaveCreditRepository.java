package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.LeaveCredit;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface LeaveCreditRepository extends JpaRepository<LeaveCredit, Long> {
    List<LeaveCredit> findByYear(Integer year);
    Optional<LeaveCredit> findByEmployeeIdAndYearAndKind(Long employeeId, Integer year, String kind);
}
