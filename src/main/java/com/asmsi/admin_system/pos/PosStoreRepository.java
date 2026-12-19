package com.asmsi.admin_system.pos;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface PosStoreRepository extends JpaRepository<PosStore, Long> {
    List<PosStore> findAllByOrderByNameAsc();
    List<PosStore> findByActiveTrueOrderByNameAsc();
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from PosStore s where s.id = ?1") Optional<PosStore> lock(Long id);
}
