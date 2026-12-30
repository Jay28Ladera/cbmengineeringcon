package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "job_orders")
public class JobOrder {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(unique = true, length = 24) private String jobOrderNumber;
    @OneToOne(optional = false) @JoinColumn(name = "quotation_id", nullable = false, unique = true)
    private Quotation quotation;
    @Column(nullable = false, length = 30) private String status = "PLANNED";
    @Column(nullable = false, updatable = false) private LocalDateTime createdAt;

    /** Set when every prerequisite is complete and the QS/QA signals that work can proceed. */
    @Column(name = "cleared_at") private LocalDateTime clearedAt;
    @Column(name = "cleared_by", length = 160) private String clearedBy;
    @Column(name = "created_by", length = 160) private String createdBy;
    /** When the work was marked completed (retention is released some months after this). */
    @Column(name = "completed_at") private LocalDateTime completedAt;

    /** Location of the job, one of those on the project managers' boxes (see JobSites). It decides which one approves. */
    @Column(name = "work_site", length = 160) private String site;

    public String getSite() { return site; }
    public void setSite(String v) { site = v; }
    public LocalDateTime getClearedAt() { return clearedAt; }
    public void setClearedAt(LocalDateTime v) { clearedAt = v; }
    public String getClearedBy() { return clearedBy; }
    public void setClearedBy(String v) { clearedBy = v; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String v) { createdBy = v; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime v) { completedAt = v; }
    public boolean isCleared() { return clearedAt != null; }

    @PrePersist void onCreate() { createdAt = LocalDateTime.now(); }
    public Long getId() { return id; }
    public String getJobOrderNumber() { return jobOrderNumber; }
    public void setJobOrderNumber(String jobOrderNumber) { this.jobOrderNumber = jobOrderNumber; }
    public Quotation getQuotation() { return quotation; }
    public void setQuotation(Quotation quotation) { this.quotation = quotation; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
