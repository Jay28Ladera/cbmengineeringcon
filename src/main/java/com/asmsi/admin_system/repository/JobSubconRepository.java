package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.JobSubcon;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface JobSubconRepository extends JpaRepository<JobSubcon, Long> {
    List<JobSubcon> findByJobOrderIdOrderByIdAsc(Long jobOrderId);
    boolean existsByJobOrderIdAndSupplierId(Long jobOrderId, Long supplierId);
}
