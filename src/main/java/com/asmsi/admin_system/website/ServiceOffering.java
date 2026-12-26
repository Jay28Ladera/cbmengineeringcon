package com.asmsi.admin_system.website;

import jakarta.persistence.*;

/** A service the client can tick on the website quote form and on the inquiry forms inside the portal. */
@Entity
@Table(name = "web_service_offering")
public class ServiceOffering {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 120) public String name;
    /** Shown on the forms only while true. Past inquiries keep the name as it was. */
    @Column(nullable = false) public boolean active = true;
    @Column(name = "sort_order", nullable = false) public int sortOrder;
}
