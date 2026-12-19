package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Stock moved between the warehouse and a store, or between two stores. An empty store id is the warehouse. */
@Entity @Table(name = "pos_transfer")
public class PosTransfer {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "from_store_id") public Long fromStoreId;
    @Column(name = "to_store_id") public Long toStoreId;
    @Column(name = "moved_on", nullable = false) public LocalDate movedOn = LocalDate.now();
    @Column(length = 300) public String note;
    @Column(name = "created_by", length = 160) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
}
