package com.asmsi.admin_system.pos;

import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosSupplierPaymentRepository extends JpaRepository<PosSupplierPayment, Long> {
    List<PosSupplierPayment> findByDeliveryIdOrderByIdAsc(Long deliveryId);
    List<PosSupplierPayment> findByPaidOnBetweenAndCancelledFalse(LocalDate from, LocalDate to);
}
