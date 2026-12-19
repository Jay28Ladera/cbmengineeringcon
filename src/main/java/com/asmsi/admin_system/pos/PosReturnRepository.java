package com.asmsi.admin_system.pos;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosReturnRepository extends JpaRepository<PosReturn, Long> {
    List<PosReturn> findBySaleIdOrderByIdAsc(Long saleId);
    List<PosReturn> findByShiftIdOrderByIdAsc(Long shiftId);
    List<PosReturn> findByReturnedAtBetweenOrderByIdAsc(LocalDateTime from, LocalDateTime to);
}
