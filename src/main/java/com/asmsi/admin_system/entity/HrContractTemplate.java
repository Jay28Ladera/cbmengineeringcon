package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** CBM's own wording of a contract. One with the code of a built-in template replaces it (see ContractTexts). */
@Entity
@Table(name = "hr_contract_template")
public class HrContractTemplate {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 40) public String code;
    /** EMPLOYEE or SUBCON */
    @Column(nullable = false, length = 10) public String party = "EMPLOYEE";
    @Column(nullable = false, length = 160) public String name;
    @Column(nullable = false, columnDefinition = "text") public String body;
    @Column(name = "updated_by", length = 160) public String updatedBy;
    @Column(name = "updated_at") public LocalDateTime updatedAt = LocalDateTime.now();
    public Long getId() { return id; }
}
