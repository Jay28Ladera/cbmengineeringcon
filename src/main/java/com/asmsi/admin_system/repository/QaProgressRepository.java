package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.QaProgress;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;

public interface QaProgressRepository extends JpaRepository<QaProgress, Long> {
    /** The newest line of every job order on or before the day; a later id wins when two were made on the same day. */
    @Query("select q from QaProgress q where q.asOf = (select max(x.asOf) from QaProgress x where x.jobOrderId = q.jobOrderId and x.asOf <= ?1) order by q.id")
    List<QaProgress> newest(LocalDate day);
    List<QaProgress> findByJobOrderIdOrderByAsOfDescIdDesc(Long jobOrderId, Pageable page);
}
