package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** One line of a store item's stock card. Quantity is signed: + in, − out. */
@Entity @Table(name = "pos_stock_move", indexes = @Index(name = "ix_pos_move_item", columnList = "store_id, material_id"))
public class PosStockMove {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(name = "material_id", nullable = false) public Long itemId;
    @Column(name = "moved_at", nullable = false) public LocalDateTime movedAt = LocalDateTime.now();
    /** DELIVERY, SALE, VOID, RETURN, TRANSFER, COUNT, OPENING, DAMAGED, LOST, CANCEL (of a delivery); ADJUST in old rows */
    @Column(nullable = false, length = 12) public String kind;
    @Column(nullable = false, precision = 14, scale = 3) public BigDecimal qty;
    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 4) public BigDecimal unitCost;
    @Column(name = "balance_after", nullable = false, precision = 14, scale = 3) public BigDecimal balanceAfter;
    @Column(name = "ref_no", length = 30) public String refNo;
    @Column(length = 300) public String note;
    @Column(name = "created_by", length = 160) public String createdBy;
}
