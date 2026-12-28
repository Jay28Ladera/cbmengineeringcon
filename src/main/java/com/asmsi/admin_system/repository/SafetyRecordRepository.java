package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.SafetyRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SafetyRecordRepository extends JpaRepository<SafetyRecord, Long> {
    List<SafetyRecord> findByJobOrderIdOrderByHeldOnDescIdDesc(Long jobOrderId);
}
