package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A cart put aside so the next customer can be served. Nothing is taken from stock. */
@Entity @Table(name = "pos_hold")
public class PosHold {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "store_id", nullable = false) public Long storeId;
    @Column(nullable = false, length = 80) public String label;
    @Column(nullable = false, length = 20000) public String cart;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
}
