package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity @Table(name = "pos_transfer_line", indexes = @Index(name = "ix_pos_transfer_line", columnList = "transfer_id"))
public class PosTransferLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "transfer_id", nullable = false) public Long transferId;
    @Column(name = "material_id", nullable = false) public Long materialId;
    @Column(nullable = false, precision = 14, scale = 3) public BigDecimal qty;
    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 4) public BigDecimal unitCost;
}
