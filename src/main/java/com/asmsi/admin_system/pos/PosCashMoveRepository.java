package com.asmsi.admin_system.pos;

import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosCashMoveRepository extends JpaRepository<PosCashMove, Long> {
    List<PosCashMove> findByShiftIdOrderByIdAsc(Long shiftId);
    /** Store id, expense: paid from the drawer. */
    @Query("select h.storeId, m from PosCashMove m, PosShift h where h.id = m.shiftId and m.kind = 'EXPENSE' and m.createdAt >= ?1 and m.createdAt < ?2 order by m.id") List<Object[]> expenses(LocalDateTime from, LocalDateTime to);
}
