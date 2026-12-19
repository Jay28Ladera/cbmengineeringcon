package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosItemRepository extends JpaRepository<PosItem, Long> {
    List<PosItem> findAllByOrderByNameAsc();
    List<PosItem> findByActiveTrueOrderByNameAsc();
    Optional<PosItem> findByBarcodeIgnoreCase(String barcode);
    Optional<PosItem> findByCodeIgnoreCase(String code);
    @Modifying @Query("update PosItem i set i.lastCost = ?2 where i.id = ?1") void setLastCost(Long id, java.math.BigDecimal cost);
    @Query("select coalesce(max(i.id), 0) from PosItem i") long lastId();
}
