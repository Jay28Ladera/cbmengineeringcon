package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.SafetyRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SafetyRecordRepository extends JpaRepository<SafetyRecord, Long> {
    List<SafetyRecord> findByJobOrderIdOrderByHeldOnDescIdDesc(Long jobOrderId);
    List<SafetyRecord> findByKindOrderByHeldOnDescIdDesc(String kind, org.springframework.data.domain.Pageable page);

    /** Rows of [job order id, kind, latest date]. */
    @org.springframework.data.jpa.repository.Query("select r.jobOrderId, r.kind, max(r.heldOn) from SafetyRecord r group by r.jobOrderId, r.kind")
    List<Object[]> latestPerJob();
}
