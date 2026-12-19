package com.asmsi.admin_system.pos;

import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosSaleLineRepository extends JpaRepository<PosSaleLine, Long> {
    List<PosSaleLine> findBySaleIdOrderByIdAsc(Long saleId);
    List<PosSaleLine> findBySaleIdIn(Collection<Long> saleIds);
}
