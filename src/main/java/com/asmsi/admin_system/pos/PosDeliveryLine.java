package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;

@Entity @Table(name = "pos_delivery_line", indexes = @Index(name = "ix_pos_delivery_line", columnList = "delivery_id"))
public class PosDeliveryLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "delivery_id", nullable = false) public Long deliveryId;
    @Column(name = "item_id", nullable = false) public Long itemId;
    @Column(nullable = false, length = 200) public String name;
    @Column(nullable = false, length = 20) public String unit;
    @Column(nullable = false, precision = 14, scale = 3) public BigDecimal qty;
    /** Unit price as charged by the supplier. */
    @Column(nullable = false, precision = 14, scale = 4) public BigDecimal price;
    /** Cost that goes into the stock, without VAT that the store can claim back. */
    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 4) public BigDecimal unitCost;
    public BigDecimal getAmount() { return qty.multiply(price).setScale(2, RoundingMode.HALF_UP); }
}
