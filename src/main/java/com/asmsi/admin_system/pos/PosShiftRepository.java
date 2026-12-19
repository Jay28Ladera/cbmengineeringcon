package com.asmsi.admin_system.pos;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosShiftRepository extends JpaRepository<PosShift, Long> {
    Optional<PosShift> findFirstByCashierIdAndStatus(Long cashierId, String status);
    /** Only the id, so the row itself is read fresh when it is locked. */
    @Query("select s.id from PosShift s where s.cashierId = ?1 and s.status = 'OPEN' order by s.id") List<Long> openIds(Long cashierId);
    List<PosShift> findByStatusAndClosedAtBetween(String status, java.time.LocalDateTime from, java.time.LocalDateTime to);
    List<PosShift> findTop100ByOrderByIdDesc();
    List<PosShift> findTop100ByCashierIdOrderByIdDesc(Long cashierId);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from PosShift s where s.id = ?1") Optional<PosShift> lock(Long id);
}
