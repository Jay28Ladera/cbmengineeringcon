package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity @Table(name = "pur_material_request_item", indexes = @Index(columnList = "request_id"))
public class MaterialRequestItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "request_id", nullable = false) public Long requestId;
    @Column(name = "material_id") public Long materialId;
    @Column(nullable = false, length = 200) public String description;
    @Column(nullable = false, precision = 14, scale = 3) public BigDecimal qty;
    @Column(nullable = false, length = 20) public String unit = "pc";
    /** Preferred brand, size or other details. */
    @Column(length = 200) public String remarks;
    @Column(name = "sort_order") public int sortOrder;
    public Long getId() { return id; }
}
