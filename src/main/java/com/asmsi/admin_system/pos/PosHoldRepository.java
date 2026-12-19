package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosHoldRepository extends JpaRepository<PosHold, Long> { List<PosHold> findByStoreIdOrderByIdAsc(Long storeId); long countByStoreId(Long storeId); }
