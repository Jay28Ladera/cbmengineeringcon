package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "quotations")
public class Quotation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(unique = true) private String quotationNumber;
    @OneToOne(optional = false) @JoinColumn(name = "inquiry_id", nullable = false, unique = true)
    private Inquiry inquiry;
    @Column(nullable = false) private String status = "DRAFT";
    @Column(nullable = false, updatable = false) private LocalDateTime createdAt;
    @Column private LocalDateTime sentAt;
    @Column private LocalDateTime decidedAt;
    @Column(length = 4000) private String terms;
    @Column(precision = 14, scale = 2) private BigDecimal taxRate = BigDecimal.ZERO;
    @Column(precision = 14, scale = 2) private BigDecimal discountAmount = BigDecimal.ZERO;
    /** Default markup on cost (percent) used by "Apply markup to all lines". Internal. */
    @Column(name = "markup_pct", precision = 7, scale = 2) private BigDecimal markupPct;
    @OneToMany(mappedBy = "quotation", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<QuotationLineItem> lineItems = new ArrayList<>();

    /** How the client is addressed: "Mr.", "Engr.", "Arch."… Printed before the name. Blank = the name alone. */
    @Column(length = 40) private String salutation;
    /** Days this quotation stays valid once sent; empty = the default in Admin › Settings. */
    @Column(name = "valid_days") private Integer validDays;
    /** Archived quotations are hidden from the list and can be restored. */
    @Column(name = "archived_at") private LocalDateTime archivedAt;
    @Column(name = "archived_by", length = 120) private String archivedBy;

    public String getSalutation() { return salutation; }
    public void setSalutation(String v) { salutation = v; }
    public Integer getValidDays() { return validDays; }
    public void setValidDays(Integer v) { validDays = v; }
    public LocalDateTime getArchivedAt() { return archivedAt; }
    public void setArchivedAt(LocalDateTime v) { archivedAt = v; }
    public String getArchivedBy() { return archivedBy; }
    public void setArchivedBy(String v) { archivedBy = v; }
    public boolean isArchived() { return archivedAt != null; }
    /** The client's name as addressed: "Engr. Juan Cruz". */
    @Transient public String getClientName() {
        String n = inquiry == null || inquiry.getFullName() == null ? "" : inquiry.getFullName();
        return salutation == null || salutation.isBlank() ? n : salutation.trim() + " " + n;
    }

    @PrePersist
    void onCreate() { createdAt = LocalDateTime.now(); }

    public Long getId() { return id; }
    public String getQuotationNumber() { return quotationNumber; }
    public void setQuotationNumber(String quotationNumber) { this.quotationNumber = quotationNumber; }
    public Inquiry getInquiry() { return inquiry; }
    public void setInquiry(Inquiry inquiry) { this.inquiry = inquiry; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getSentAt() { return sentAt; }
    public void setSentAt(LocalDateTime sentAt) { this.sentAt = sentAt; }
    public LocalDateTime getDecidedAt() { return decidedAt; }
    public void setDecidedAt(LocalDateTime decidedAt) { this.decidedAt = decidedAt; }
    public String getTerms() { return terms; }
    public void setTerms(String terms) { this.terms = terms; }
    public BigDecimal getTaxRate() { return taxRate == null ? BigDecimal.ZERO : taxRate; }
    public void setTaxRate(BigDecimal taxRate) { this.taxRate = taxRate; }
    public BigDecimal getDiscountAmount() { return discountAmount == null ? BigDecimal.ZERO : discountAmount; }
    public void setDiscountAmount(BigDecimal discountAmount) { this.discountAmount = discountAmount; }
    public BigDecimal getMarkupPct() { return markupPct; }
    public void setMarkupPct(BigDecimal markupPct) { this.markupPct = markupPct; }
    public List<QuotationLineItem> getLineItems() { return lineItems; }
    public void setLineItems(List<QuotationLineItem> lineItems) { this.lineItems = lineItems; }
    public void addLineItem(QuotationLineItem item) { lineItems.add(item); item.setQuotation(this); }
    public void clearLineItems() { lineItems.clear(); }

    @Transient
    public BigDecimal getSubtotal() {
        return lineItems.stream().map(QuotationLineItem::getLineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
    @Transient
    public BigDecimal getTaxAmount() { return getSubtotal().subtract(getDiscountAmount()).max(BigDecimal.ZERO).multiply(getTaxRate()).divide(new BigDecimal("100"), 2, java.math.RoundingMode.HALF_UP); }
    @Transient
    public BigDecimal getGrandTotal() { return getSubtotal().subtract(getDiscountAmount()).max(BigDecimal.ZERO).add(getTaxAmount()); }

    // ---- internal costing (never printed for the client)
    @Transient public BigDecimal getNetSelling() { return getSubtotal().subtract(getDiscountAmount()).max(BigDecimal.ZERO); }
    @Transient public BigDecimal getTotalCost() { return lineItems.stream().map(QuotationLineItem::getLineCost).reduce(BigDecimal.ZERO, BigDecimal::add); }
    @Transient public BigDecimal getCostOf(String kind) {
        return lineItems.stream().filter(i -> kind.equals(i.getKind())).map(QuotationLineItem::getLineCost).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
    @Transient public BigDecimal getMaterialCost() { return getCostOf("MATERIAL"); }
    @Transient public BigDecimal getGrossProfit() { return getNetSelling().subtract(getTotalCost()); }
    /** Gross profit as a percent of the selling price (before tax); null when nothing is priced. */
    @Transient public BigDecimal getMarginPct() {
        BigDecimal sell = getNetSelling();
        return sell.signum() == 0 ? null : getGrossProfit().multiply(new BigDecimal("100")).divide(sell, 1, java.math.RoundingMode.HALF_UP);
    }
    @Transient public long getUncostedCount() { return lineItems.stream().filter(i -> !i.isCosted()).count(); }
    @Transient public boolean isCosted() { return lineItems.stream().anyMatch(QuotationLineItem::isCosted); }
}
