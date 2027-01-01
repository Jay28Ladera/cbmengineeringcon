package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** A delivery received into stock (receiving report). */
@Entity @Table(name = "inv_stock_receipt")
public class StockReceipt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "received_on", nullable = false) public LocalDate receivedOn;
    @Column(name = "supplier_id") public Long supplierId;
    @Column(name = "po_id") public Long poId;
    @Column(name = "dr_number", length = 60) public String drNumber;
    @Column(name = "invoice_number", length = 60) public String invoiceNumber;
    @Column(name = "received_by", length = 120) public String receivedBy;
    /** Where the supplier released the materials: WAREHOUSE or SITE. Null (older receipts) = not stated. */
    @Column(name = "delivered_to", length = 10) public String deliveredTo;
    public String deliveredLabel() { return "SITE".equals(deliveredTo) ? "Project site" : "WAREHOUSE".equals(deliveredTo) ? "Warehouse" : "—"; }
    /** Location the delivery was put in (acc_office). */
    @Column(name = "office_id") public Long officeId;
    /** The job order it was delivered to, when it went straight to the site. */
    @Column(name = "job_order_id") public Long jobOrderId;
    @Column(length = 600) public String notes;
    @Column(nullable = false) public boolean voided;
    @Column(name = "void_reason", length = 300) public String voidReason;
    @Column(name = "created_by", length = 120) public String createdBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public Long getId() { return id; }
}
