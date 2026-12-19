package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** On-hand quantity and moving average cost of one item in one store. Changed only by PosStockService. */
@Entity @Table(name = "pos_stock", uniqueConstraints = @UniqueConstraint(columnNames = {"store_id", "material_id"}))
public class PosStock {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(name = "material_id", nullable = false) public Long materialId;
    @Column(name = "on_hand", nullable = false, precision = 14, scale = 3) public BigDecimal onHand = BigDecimal.ZERO;
    @Column(name = "avg_cost", nullable = false, precision = 14, scale = 4) public BigDecimal avgCost = BigDecimal.ZERO;
    @Column(name = "reorder_level", precision = 14, scale = 3) public BigDecimal reorderLevel;
    public boolean isLow() { return reorderLevel != null && reorderLevel.signum() > 0 && onHand.compareTo(reorderLevel) <= 0; }
    public BigDecimal getValue() { return onHand.multiply(avgCost).setScale(2, RoundingMode.HALF_UP); }
}
