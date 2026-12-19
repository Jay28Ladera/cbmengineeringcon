package com.asmsi.admin_system.pos;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosSaleRepository extends JpaRepository<PosSale, Long> {
    Optional<PosSale> findByClientKey(String key);
    @Query("select s.shiftId from PosSale s where s.id = ?1") Optional<Long> shiftOf(Long id);
    List<PosSale> findByShiftIdOrderByIdDesc(Long shiftId);
    List<PosSale> findTop200ByCustomerIdOrderByIdDesc(Long customerId);
    List<PosSale> findTop300BySoldAtBetweenOrderByIdDesc(LocalDateTime from, LocalDateTime to);
    List<PosSale> findBySoldAtBetweenOrderByIdAsc(LocalDateTime from, LocalDateTime to);
    List<PosSale> findTop50ByNumberContainingIgnoreCaseOrInvoiceNoContainingIgnoreCaseOrCustomerNameContainingIgnoreCaseOrderByIdDesc(String a, String b, String c);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from PosSale s where s.id = ?1") Optional<PosSale> lock(Long id);
    @Query("select coalesce(sum(s.cost), 0) from PosSale s, PosShift h where h.id = s.shiftId and h.status = 'OPEN' and s.status = 'COMPLETED'")
    BigDecimal costInOpenShifts();
}
