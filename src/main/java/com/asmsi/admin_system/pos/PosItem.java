package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;

/**
 * Something the stores sell. The stores' own list: not connected to the Materials of the Inventory module.
 * Prices include VAT. An item without a price doesn't appear at the till.
 */
@Entity @Table(name = "pos_item")
public class PosItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 40) public String code;
    @Column(nullable = false, length = 200) public String name;
    @Column(nullable = false, length = 20) public String unit = "pc";
    @Column(length = 80) public String category;
    @Column(unique = true, length = 60) public String barcode;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal price = BigDecimal.ZERO;
    /** For customers marked as contractors; empty = same as the regular price. */
    @Column(name = "contractor_price", precision = 14, scale = 2) public BigDecimal contractorPrice;
    /** Latest cost from a supplier or the opening stock, without VAT. */
    @Column(name = "last_cost", nullable = false, precision = 14, scale = 4) public BigDecimal lastCost = BigDecimal.ZERO;
    @Column(name = "vat_exempt", nullable = false) public boolean vatExempt;
    /** Can be sold by the metre, kilo, etc. (2.5), not only in whole pieces. */
    @Column(name = "allow_decimal", nullable = false) public boolean allowDecimal;
    @Column(nullable = false) public boolean active = true;
    public BigDecimal priceFor(boolean contractor) { return contractor && contractorPrice != null && contractorPrice.signum() > 0 ? contractorPrice : price; }
    public boolean isPriced() { return price.signum() > 0; }
}
