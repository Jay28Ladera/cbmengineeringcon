package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Materials moved from one location to another (Head Office to Manila…). The batches and their costs go along. */
@Entity @Table(name = "inv_stock_transfer")
public class StockTransfer {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "moved_on", nullable = false) public LocalDate movedOn;
    @Column(name = "from_office", nullable = false) public Long fromOffice;
    @Column(name = "to_office", nullable = false) public Long toOffice;
    @Column(name = "received_by", length = 120) public String receivedBy;
    @Column(length = 300) public String note;
    @Column(name = "created_by", length = 120) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public Long getId() { return id; }
}
