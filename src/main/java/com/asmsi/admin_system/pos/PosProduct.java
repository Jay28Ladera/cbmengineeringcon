package com.asmsi.admin_system.pos;

import jakarta.persistence.*;
import java.math.BigDecimal;

/** How a material is sold: price, barcode and VAT. Prices include VAT. A material without a price is not sold. */
@Entity @Table(name = "pos_product")
public class PosProduct {
    @Id @Column(name = "material_id") public Long materialId;
    @Column(unique = true, length = 60) public String barcode;
    @Column(nullable = false, precision = 14, scale = 2) public BigDecimal price = BigDecimal.ZERO;
    /** For customers marked as contractors; empty = same as the regular price. */
    @Column(name = "contractor_price", precision = 14, scale = 2) public BigDecimal contractorPrice;
    @Column(name = "vat_exempt", nullable = false) public boolean vatExempt;
    /** Can be sold by the metre, kilo, etc. (2.5), not only in whole pieces. */
    @Column(name = "allow_decimal", nullable = false) public boolean allowDecimal;
    @Column(nullable = false) public boolean active = true;
    public BigDecimal priceFor(boolean contractor) { return contractor && contractorPrice != null && contractorPrice.signum() > 0 ? contractorPrice : price; }
}
