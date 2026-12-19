package com.asmsi.admin_system.pos;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosStockMoveRepository extends JpaRepository<PosStockMove, Long> {
    List<PosStockMove> findTop300ByStoreIdAndItemIdOrderByIdDesc(Long storeId, Long itemId);
    boolean existsByStoreIdAndItemId(Long storeId, Long itemId);
    /** Value of count differences, damage and losses per store: negative = lost. */
    @Query("select m.storeId, sum(m.qty * m.unitCost) from PosStockMove m where m.kind in ('COUNT', 'DAMAGED', 'LOST', 'ADJUST') and m.movedAt >= ?1 and m.movedAt < ?2 group by m.storeId")
    List<Object[]> adjusted(LocalDateTime from, LocalDateTime to);
}
