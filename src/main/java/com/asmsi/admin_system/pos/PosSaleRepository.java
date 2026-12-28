package com.asmsi.admin_system.pos;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosSaleRepository extends JpaRepository<PosSale, Long> {
    Optional<PosSale> findByClientKey(String key);
    /** The highest receipt number of a store that starts with this ("MAIN-%"); null when there is none. */
    @Query("select max(s.number) from PosSale s where s.storeId = ?1 and s.number like ?2") String lastNumber(Long storeId, String like);
    @Query("select s.shiftId from PosSale s where s.id = ?1") Optional<Long> shiftOf(Long id);
    List<PosSale> findByShiftIdOrderByIdDesc(Long shiftId);
    List<PosSale> findTop200ByCustomerIdOrderByIdDesc(Long customerId);
    List<PosSale> findTop300BySoldAtBetweenOrderByIdDesc(LocalDateTime from, LocalDateTime to);
    List<PosSale> findBySoldAtBetweenOrderByIdAsc(LocalDateTime from, LocalDateTime to);
    List<PosSale> findTop50ByNumberContainingIgnoreCaseOrInvoiceNoContainingIgnoreCaseOrCustomerNameContainingIgnoreCaseOrderByIdDesc(String a, String b, String c);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from PosSale s where s.id = ?1") Optional<PosSale> lock(Long id);
}
