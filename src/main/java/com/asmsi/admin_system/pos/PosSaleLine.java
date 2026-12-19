package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;

@Entity @Table(name = "pos_sale_line", indexes = @Index(name = "ix_pos_sale_line", columnList = "sale_id"))
public class PosSaleLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "sale_id", nullable = false) public Long saleId;
    @Column(name = "material_id", nullable = false) public Long materialId;
    @Column(nullable = false, length = 40) public String code;
    @Column(nullable = false, length = 200) public String name;
    @Column(nullable = false, length = 20) public String unit;
    @Column(nullable = false, precision = 14, scale = 3) public BigDecimal qty;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal price;
    /** Discount on this line; a discount on the whole sale is shared out in amount only. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal discount = BigDecimal.ZERO;
    /** What was really paid for the line, after every discount, VAT included. */
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal amount;
    @Column(name = "vat_exempt", nullable = false) public boolean vatExempt;
    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 4) public BigDecimal unitCost = BigDecimal.ZERO;
    @Column(name = "returned_qty", nullable = false, precision = 14, scale = 3) public BigDecimal returnedQty = BigDecimal.ZERO;
    @Column(name = "returned_amount", nullable = false, precision = 14, scale = 2) public BigDecimal returnedAmount = BigDecimal.ZERO;
    public BigDecimal getLeft() { return qty.subtract(returnedQty); }
    /** Quantity times price, less this line's own discount. */
    public BigDecimal getShown() { return qty.multiply(price).setScale(2, RoundingMode.HALF_UP).subtract(discount); }
}
