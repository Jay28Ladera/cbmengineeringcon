package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosStockMoveRepository extends JpaRepository<PosStockMove, Long> {
    List<PosStockMove> findTop300ByStoreIdAndMaterialIdOrderByIdDesc(Long storeId, Long materialId);
}
