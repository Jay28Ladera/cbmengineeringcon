package com.asmsi.admin_system.pos;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosDeliveryRepository extends JpaRepository<PosDelivery, Long> {
    List<PosDelivery> findTop200ByOrderByIdDesc();
    List<PosDelivery> findByReceivedOnBetween(LocalDate from, LocalDate to);
    @Query("select d from PosDelivery d where d.cancelled = false and d.total > d.paid order by d.dueOn, d.id") List<PosDelivery> unpaid();
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select d from PosDelivery d where d.id = ?1") Optional<PosDelivery> lock(Long id);
    @Query("select d.storeId from PosDelivery d where d.id = ?1") Optional<Long> storeOf(Long id);
}
