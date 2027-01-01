package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** A repair or maintenance of a vehicle (or of any other tool): what broke, what was done and what it cost. A record only; the books are not touched. */
@Entity @Table(name = "inv_repair", indexes = { @Index(columnList = "tool_id, started_on") })
public class VehicleRepair {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, length = 30) public String number;
    @Column(name = "tool_id", nullable = false) public Long toolId;
    @Column(name = "started_on", nullable = false) public LocalDate startedOn;
    /** Empty while it is still being repaired. */
    @Column(name = "finished_on") public LocalDate finishedOn;
    @Column(nullable = false, length = 1000) public String problem;
    @Column(name = "work_done", length = 1000) public String workDone;
    @Column(length = 160) public String shop;
    @Column public Integer odometer;
    @Column(name = "parts_cost", nullable = false, precision = 14, scale = 2) public BigDecimal partsCost = BigDecimal.ZERO;
    @Column(name = "labor_cost", nullable = false, precision = 14, scale = 2) public BigDecimal laborCost = BigDecimal.ZERO;
    @Column(name = "other_cost", nullable = false, precision = 14, scale = 2) public BigDecimal otherCost = BigDecimal.ZERO;
    /** Receipt or voucher number, to find it in Accounting. */
    @Column(name = "receipt_no", length = 120) public String receiptNo;
    @Column(name = "recorded_by", length = 160) public String recordedBy;
    @Column(name = "updated_at") public LocalDateTime updatedAt = LocalDateTime.now();
    public Long getId() { return id; }
    public boolean isOpen() { return finishedOn == null; }
    public BigDecimal getTotal() { return partsCost.add(laborCost).add(otherCost); }
}
