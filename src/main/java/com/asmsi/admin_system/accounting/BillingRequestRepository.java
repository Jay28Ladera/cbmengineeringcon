package com.asmsi.admin_system.accounting;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface BillingRequestRepository extends JpaRepository<BillingRequest, Long> {
    List<BillingRequest> findByJobOrderIdOrderByIdDesc(Long jobOrderId);
    List<BillingRequest> findByStatusOrderByIdAsc(String status);
    List<BillingRequest> findByJobOrderIdAndStatus(Long jobOrderId, String status);
}
