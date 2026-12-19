package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** Something a job order needs before work can start: JHA, safety permit, client PO… */
@Entity
@Table(name = "job_prerequisite", indexes = @Index(columnList = "job_order_id"))
public class JobPrerequisite {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "job_order_id", nullable = false) public Long jobOrderId;
    @Column(nullable = false, length = 200) public String name;
    @Column(name = "done_at") public LocalDateTime doneAt;
    @Column(name = "done_by", length = 160) public String doneBy;

    public Long getId() { return id; }
    public boolean isDone() { return doneAt != null; }
}
