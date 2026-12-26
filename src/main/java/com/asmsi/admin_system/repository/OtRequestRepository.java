package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.OtRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface OtRequestRepository extends JpaRepository<OtRequest, Long> {
    List<OtRequest> findByPeriodIdOrderByWorkDateAscEmployeeIdAsc(Long periodId);
    java.util.Optional<OtRequest> findByPeriodIdAndEmployeeIdAndWorkDate(Long periodId, Long employeeId, java.time.LocalDate workDate);
    List<OtRequest> findTop30ByEmployeeIdOrderByWorkDateDesc(Long employeeId);
    long countByStatus(String status);
    long countByPeriodIdAndStatus(Long periodId, String status);
    @org.springframework.data.jpa.repository.Query("select o.periodId, count(o) from OtRequest o where o.status = :status group by o.periodId")
    java.util.List<Object[]> countByPeriodForStatus(@org.springframework.data.repository.query.Param("status") String status);
}
