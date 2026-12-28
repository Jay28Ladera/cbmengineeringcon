package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One batch of a material at one location: the same material bought at another price is another batch. Stock leaves the
 * oldest batch first, unless one is chosen. A batch with nothing left is kept as history.
 */
@Entity @Table(name = "inv_batch", indexes = { @Index(columnList = "material_id"), @Index(columnList = "ref_no") })
public class StockBatch {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "material_id", nullable = false) public Long materialId;
    /** B1, B2… counted per material. Keeps its number when moved to another location. */
    @Column(nullable = false, length = 20) public String number;
    @Column(length = 80) public String brand;
    /** Where it is kept (acc_office). */
    @Column(name = "office_id") public Long officeId;
    @Column(name = "supplier_id") public Long supplierId;
    @Column(name = "received_on", nullable = false) public LocalDate receivedOn;
    @Column(name = "ref_no", length = 30) public String refNo;
    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 4) public BigDecimal unitCost = BigDecimal.ZERO;
    @Column(name = "qty_in", nullable = false, precision = 14, scale = 3) public BigDecimal qtyIn = BigDecimal.ZERO;
    @Column(name = "qty_left", nullable = false, precision = 14, scale = 3) public BigDecimal qtyLeft = BigDecimal.ZERO;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();

    public Long getId() { return id; }
    public boolean isOpen() { return qtyLeft.signum() > 0; }
    public String getLabel() { return number + (brand == null ? "" : " · " + brand); }
    public BigDecimal getValue() { return qtyLeft.multiply(unitCost).setScale(2, java.math.RoundingMode.HALF_UP); }
}
