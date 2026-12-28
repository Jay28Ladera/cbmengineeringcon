package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface StockBatchTakeRepository extends JpaRepository<StockBatchTake, Long> {
    List<StockBatchTake> findByMovementId(Long movementId);
}
