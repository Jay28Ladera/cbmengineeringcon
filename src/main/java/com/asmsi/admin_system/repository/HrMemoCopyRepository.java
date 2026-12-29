package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.HrMemoCopy;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;

public interface HrMemoCopyRepository extends JpaRepository<HrMemoCopy, Long> {
    List<HrMemoCopy> findByMemoIdOrderByEmployeeNameAsc(Long memoId);
    List<HrMemoCopy> findByEmployeeIdOrderByIdDesc(Long employeeId);
    Optional<HrMemoCopy> findByPublicToken(String token);
    /** Rows of [memo id, copies, signed, explanations]. */
    @org.springframework.data.jpa.repository.Query("select c.memoId, count(c), count(c.signedAt), count(c.repliedAt), min(c.employeeName) from HrMemoCopy c group by c.memoId")
    List<Object[]> countByMemo();
}
