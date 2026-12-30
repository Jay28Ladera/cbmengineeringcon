package com.asmsi.admin_system.accounting;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;
import java.util.List;

public interface BillingRequestRepository extends JpaRepository<BillingRequest, Long> {
    List<BillingRequest> findByJobOrderIdOrderByIdDesc(Long jobOrderId);
    List<BillingRequest> findByStatusOrderByIdAsc(String status);
    List<BillingRequest> findByStatusInOrderByIdAsc(Collection<String> statuses);
    List<BillingRequest> findByJobOrderIdAndStatusOrderByIdAsc(Long jobOrderId, String status);
    List<BillingRequest> findByJobOrderIdAndStatusIn(Long jobOrderId, Collection<String> statuses);
    List<BillingRequest> findByBillingId(Long billingId);
}
