package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;
import java.math.BigDecimal;

/** How much a stock movement took from (−) or put into (+) a batch, so voiding it goes back to the same batches. */
@Entity @Table(name = "inv_batch_take", indexes = { @Index(columnList = "movement_id"), @Index(columnList = "batch_id") })
public class StockBatchTake {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "movement_id", nullable = false) public Long movementId;
    @Column(name = "batch_id", nullable = false) public Long batchId;
    @Column(nullable = false, precision = 14, scale = 3) public BigDecimal qty;
    public StockBatchTake() {}
    public StockBatchTake(Long movementId, Long batchId, BigDecimal qty) { this.movementId = movementId; this.batchId = batchId; this.qty = qty; }
}
