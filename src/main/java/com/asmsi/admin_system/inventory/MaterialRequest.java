package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Material requisition form (MRF) from the site. The site engineer files it, the Project Manager approves it,
 * and the QS turns it into a canvass, which carries the MRF number.
 */
@Entity @Table(name = "pur_material_request")
public class MaterialRequest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 30) public String number;
    @Column(name = "job_order_id") public Long jobOrderId;
    @Column(name = "needed_by") public LocalDate neededBy;
    /** Where on the site the materials go, or why they are needed. */
    @Column(length = 1000) public String notes;
    /** PENDING (PM or OM), CHECKED (waiting for the General Manager, only when someone is ticked for the final approval), APPROVED, RETURNED (for revision), CANVASSED, CANCELLED. */
    @Column(nullable = false, length = 12) public String status = "PENDING";
    @Column(name = "requested_by", length = 160) public String requestedBy;
    @Column(name = "requested_by_id") public Long requestedById;
    @Column(name = "requested_at") public LocalDateTime requestedAt;
    @Column(name = "checked_by", length = 160) public String checkedBy;
    @Column(name = "checked_at") public LocalDateTime checkedAt;
    @Column(name = "decided_by", length = 160) public String decidedBy;
    @Column(name = "decided_at") public LocalDateTime decidedAt;
    @Column(name = "noted_by", length = 160) public String notedBy;
    @Column(name = "noted_at") public LocalDateTime notedAt;
    @Column(name = "return_note", length = 600) public String returnNote;
    @Column(name = "canvass_id") public Long canvassId;

    public Long getId() { return id; }
    public boolean isPending() { return "PENDING".equals(status) || "CHECKED".equals(status); }
    public boolean isChecked() { return "CHECKED".equals(status); }
    public boolean isApproved() { return "APPROVED".equals(status); }
    /** The requester can still change it. */
    public boolean isEditable() { return "PENDING".equals(status) || "RETURNED".equals(status); }
    public String getStatusLabel() {
        return switch (status) { case "PENDING" -> "Waiting for PM or OM"; case "CHECKED" -> "Waiting for GM"; case "APPROVED" -> "Approved"; case "RETURNED" -> "For revision"; case "CANVASSED" -> "In canvass"; default -> "Cancelled"; };
    }
    public String getStatusClass() {
        return switch (status) { case "PENDING", "CHECKED" -> "status-new"; case "APPROVED", "CANVASSED" -> "status-accepted"; case "RETURNED" -> "status-sent"; default -> "status-rejected"; };
    }
}
