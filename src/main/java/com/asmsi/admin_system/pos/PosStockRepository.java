package com.asmsi.admin_system.pos;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosStockRepository extends JpaRepository<PosStock, Long> {
    List<PosStock> findByStoreId(Long storeId);
    Optional<PosStock> findByStoreIdAndMaterialId(Long storeId, Long materialId);
    /** Always in the same order, so two tills selling the same items never wait on each other forever. */
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from PosStock s where s.storeId = ?1 and s.materialId in ?2 order by s.materialId")
    List<PosStock> lock(Long storeId, Collection<Long> materialIds);
}
