package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface VehicleRepairRepository extends JpaRepository<VehicleRepair, Long> {
    List<VehicleRepair> findByToolIdOrderByStartedOnDescIdDesc(Long toolId);
    List<VehicleRepair> findByFinishedOnIsNull();
    boolean existsByToolId(Long toolId);
}
