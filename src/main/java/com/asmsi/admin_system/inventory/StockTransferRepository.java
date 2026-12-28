package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface StockTransferRepository extends JpaRepository<StockTransfer, Long> {
    List<StockTransfer> findTop200ByOrderByIdDesc();
}
