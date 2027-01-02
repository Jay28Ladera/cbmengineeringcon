package com.asmsi.admin_system.inventory;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;

public interface VehicleCheckRepository extends JpaRepository<VehicleCheck, Long> {
    boolean existsByToolId(Long toolId);
    /** The last checklist of every vehicle (the last row of a vehicle wins). */
    @Query("select c from VehicleCheck c where c.recordedAt = (select max(x.recordedAt) from VehicleCheck x where x.toolId = c.toolId) order by c.id")
    List<VehicleCheck> lastOfEach();
    @Query("select c from VehicleCheck c where (?1 is null or c.toolId = ?1) and c.checkedOn >= ?2 and c.checkedOn <= ?3 order by c.recordedAt desc, c.id desc")
    List<VehicleCheck> between(Long toolId, LocalDate from, LocalDate to, Pageable page);
}
