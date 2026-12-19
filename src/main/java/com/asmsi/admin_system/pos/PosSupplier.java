package com.asmsi.admin_system.pos;

import jakarta.persistence.*;

/** A supplier of the stores. Separate from the suppliers in Purchasing. */
@Entity @Table(name = "pos_supplier")
public class PosSupplier {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, length = 160) public String name;
    @Column(length = 120) public String contact;
    @Column(length = 60) public String phone;
    @Column(length = 40) public String tin;
    @Column(length = 300) public String address;
    /** Days to pay, e.g. 30; zero = cash on delivery. */
    @Column(name = "terms_days", nullable = false) public int termsDays;
    @Column(nullable = false) public boolean active = true;
}
