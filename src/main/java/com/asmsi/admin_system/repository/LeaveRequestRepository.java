package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.LeaveRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.time.LocalDate;
import java.util.List;

public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, Long> {
    @Query("select l from LeaveRequest l where l.startDate <= :to and l.endDate >= :from order by l.startDate desc, l.id desc")
    List<LeaveRequest> overlapping(LocalDate from, LocalDate to);
    List<LeaveRequest> findByStatusOrderByStartDateAsc(String status);
    List<LeaveRequest> findTop50ByEmployeeIdOrderByStartDateDesc(Long employeeId);
    long countByStatus(String status);
}
