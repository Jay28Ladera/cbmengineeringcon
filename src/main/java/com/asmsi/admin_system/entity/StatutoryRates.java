package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** SSS, PhilHealth, Pag-IBIG and withholding tax figures typed in Pay rules (single row). No row = the figures built into Statutory. */
@Entity
@Table(name = "hr_statutory_rates")
public class StatutoryRates {
    @Id public Long id = 1L;
    /** Shares in percent of the salary credit. */
    @Column(name = "sss_ee", precision = 7, scale = 4) public BigDecimal sssEe;
    @Column(name = "sss_er", precision = 7, scale = 4) public BigDecimal sssEr;
    @Column(name = "sss_min", precision = 12, scale = 2) public BigDecimal sssMin;
    @Column(name = "sss_max", precision = 12, scale = 2) public BigDecimal sssMax;
    @Column(name = "ec_low", precision = 12, scale = 2) public BigDecimal ecLow;
    @Column(name = "ec_high", precision = 12, scale = 2) public BigDecimal ecHigh;
    @Column(name = "ec_threshold", precision = 12, scale = 2) public BigDecimal ecThreshold;
    /** Total PhilHealth premium in percent, shared half and half. */
    @Column(name = "ph_rate", precision = 7, scale = 4) public BigDecimal phRate;
    @Column(name = "ph_floor", precision = 12, scale = 2) public BigDecimal phFloor;
    @Column(name = "ph_ceiling", precision = 12, scale = 2) public BigDecimal phCeiling;
    @Column(name = "pi_rate", precision = 7, scale = 4) public BigDecimal piRate;
    @Column(name = "pi_low_rate", precision = 7, scale = 4) public BigDecimal piLowRate;
    @Column(name = "pi_cap", precision = 12, scale = 2) public BigDecimal piCap;
    @Column(name = "pi_low", precision = 12, scale = 2) public BigDecimal piLow;
    /** Yearly ceiling of non-taxable 13th month pay and other benefits. */
    @Column(name = "benefits_ceiling", precision = 14, scale = 2) public BigDecimal benefitsCeiling;
    /** Annual tax table: "over|base tax|percent of the excess", separated by semicolons. */
    @Column(name = "tax_table", length = 1000) public String taxTable;
    @Column(name = "updated_by", length = 120) public String updatedBy;
    @Column(name = "updated_at") public LocalDateTime updatedAt;
}
