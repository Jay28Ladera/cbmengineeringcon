package com.asmsi.admin_system.accounting;

import jakarta.persistence.*;

/** An office or store that operating expenses are split by (Head Office, Manila, Mandaue…). Edited in Admin expenses. */
@Entity
@Table(name = "acc_office")
public class ExpenseOffice {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, length = 80) public String name;
    @Column(nullable = false) public boolean active = true;
    @Column(name = "sort_order", nullable = false) public int sortOrder;
    public ExpenseOffice() {}
    public ExpenseOffice(String name, int sortOrder) { this.name = name; this.sortOrder = sortOrder; }
    public Long getId() { return id; }
}
