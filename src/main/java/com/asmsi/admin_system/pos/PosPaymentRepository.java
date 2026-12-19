package com.asmsi.admin_system.pos;

import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosPaymentRepository extends JpaRepository<PosPayment, Long> {
    List<PosPayment> findBySaleIdOrderByIdAsc(Long saleId);
    @Query("select p.method, sum(p.amount) from PosPayment p where p.shiftId = ?1 group by p.method") List<Object[]> byMethod(Long shiftId);
    @Query("select p.method, sum(p.amount) from PosPayment p where p.shiftId = ?1 and p.collectionId is not null group by p.method") List<Object[]> collectedByMethod(Long shiftId);
    @Query("select h.storeId, p.method, sum(p.amount) from PosPayment p, PosShift h where h.id = p.shiftId and p.paidAt >= ?1 and p.paidAt < ?2 group by h.storeId, p.method") List<Object[]> between(LocalDateTime from, LocalDateTime to);
}
