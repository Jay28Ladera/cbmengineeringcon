package com.asmsi.admin_system.pos;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosCustomerRepository extends JpaRepository<PosCustomer, Long> {
    List<PosCustomer> findAllByOrderByNameAsc();
    List<PosCustomer> findByActiveTrueOrderByNameAsc();
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select c from PosCustomer c where c.id = ?1") Optional<PosCustomer> lock(Long id);
}
