package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity @Table(name = "pos_return_line", indexes = @Index(name = "ix_pos_return_line", columnList = "return_id"))
public class PosReturnLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "return_id", nullable = false) public Long returnId;
    @Column(name = "sale_line_id", nullable = false) public Long saleLineId;
    @Column(name = "material_id", nullable = false) public Long materialId;
    @Column(nullable = false, length = 200) public String name;
    @Column(nullable = false, precision = 14, scale = 3) public BigDecimal qty;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal amount;
    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 4) public BigDecimal unitCost;
}
