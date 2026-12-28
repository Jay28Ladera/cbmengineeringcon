package com.asmsi.admin_system.admin;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** System-wide defaults (one row, id 1). Edited in Admin › Settings. */
@Entity
@Table(name = "sys_settings")
public class AppSettings {
    @Id public Long id = 1L;
    /** VAT/tax % put on a new quotation. */
    @Column(name = "quote_tax_rate", precision = 6, scale = 2) public BigDecimal quoteTaxRate = BigDecimal.ZERO;
    /** Terms and notes put on a new quotation. */
    @Column(name = "quote_terms", length = 4000) public String quoteTerms;
    /** Days a sent quotation stays valid (pre-filled when sending). */
    @Column(name = "quote_valid_days") public Integer quoteValidDays = 30;
    /** Days to keep the audit trail; 0 = keep everything. */
    @Column(name = "audit_keep_days") public Integer auditKeepDays = 0;
    /** Everyone enters a code at sign-in, by email unless they set up an authenticator app. */
    @Column(name = "login_code_required") public Boolean loginCodeRequired = Boolean.TRUE;
    /** After a code, that browser isn't asked again for this many days. 0 = a code at every sign-in. */
    @Column(name = "login_code_days") public Integer loginCodeDays = 7;
    /** Bills, billings, collections, vouchers, petty cash, remittances and 2307s need a file attached. */
    @Column(name = "require_files") public Boolean requireFiles = Boolean.TRUE;
    /** Labor rates that do not come from HR, one per line: "Helper = 650". Offered when costing labor on a quotation. */
    @Column(name = "general_rates", length = 4000) public String generalRates;
    /** Added to the cost of warehouse stock when a job order uses it, in %. Can be changed on each issuance. */
    @Column(name = "issue_markup", precision = 6, scale = 2) public BigDecimal issueMarkup;
    public BigDecimal getIssueMarkup() { return issueMarkup == null ? BigDecimal.ZERO : issueMarkup; }
    @Column(name = "updated_by", length = 120) public String updatedBy;
    @Column(name = "updated_at") public LocalDateTime updatedAt;

    public BigDecimal getQuoteTaxRate() { return quoteTaxRate == null ? BigDecimal.ZERO : quoteTaxRate; }
    public int getQuoteValidDays() { return quoteValidDays == null || quoteValidDays < 1 ? 30 : quoteValidDays; }
    public boolean isLoginCodeRequired() { return loginCodeRequired == null || loginCodeRequired; }
    public int getLoginCodeDays() { return loginCodeDays == null ? 7 : Math.max(0, Math.min(90, loginCodeDays)); }
    public boolean isRequireFiles() { return requireFiles == null || requireFiles; }

    /** Evaluation criteria and their weights, one per line: "Quality of work = 25". */
    @Column(name = "eval_criteria", length = 2000) public String evalCriteria;
    /** From CBM's performance appraisal form. */
    public static final String CRITERIA = "Problem solving & decision-making = 10\nAdherence to schedules & deadlines = 10\nCommitments = 15\nQuality of work = 20\nTeamwork = 10\nAttitudes = 15\nAdherence to company rules and regulations = 10\nPotential = 10";
    /** The list before CBM's form was used; settings saved with it unchanged count as not set. */
    private static final String FIRST_CRITERIA = "Quality of work = 25\nProductivity = 20\nAttendance and punctuality = 15\nSafety and following rules = 15\nTeamwork and communication = 15\nInitiative = 10";
    public String getCriteriaText() {
        boolean unset = parseRates(evalCriteria).isEmpty() || evalCriteria.replace("\r", "").strip().equals(FIRST_CRITERIA);
        return unset ? CRITERIA : evalCriteria;
    }
    public java.util.List<GeneralRate> evaluationCriteria() { return parseRates(getCriteriaText()); }
    public static java.util.List<GeneralRate> criteriaOf(String text) { return parseRates(text); }

    private static final java.util.Map<String, String> CRITERIA_HELP = java.util.Map.of(
            "problem solving & decision-making", "Solves problems with or without supervision; understands and resolves complex issues; decides well",
            "adherence to schedules & deadlines", "Manages time well; acts on delayed tasks or assignments",
            "commitments", "Exceeds expectations; improves own skills; open to feedback; punctuality, tardiness and absences",
            "quality of work", "Efficient; meets project deadlines; good understanding of job responsibilities",
            "teamwork", "Communicates; works well with teammates to reach the goal; reliable",
            "attitudes", "Optimistic, respectful, ethical, cooperative; willing to correct past mistakes",
            "adherence to company rules and regulations", "Number of offenses committed within the year",
            "potential", "Current and future performance; strengths and areas to improve; growth and skills");
    public static String criterionHelp(String name) { return CRITERIA_HELP.getOrDefault(name.toLowerCase(), ""); }

    /** What a safety inspection checks, one per line. */
    @Column(name = "safety_checklist", length = 4000) public String safetyChecklist;
    public static final String SAFETY = String.join("\n", "Hard hats, safety shoes and vests are worn", "Harness and lifeline are used for work at height",
            "Scaffolds and ladders are complete and stable", "Openings and edges are covered or barricaded", "Power tools, cords and panels are in good condition",
            "Power is locked out and tagged before work on equipment", "Hot work has a permit and a fire extinguisher close by", "Refrigerant and gas cylinders are upright, secured and capped",
            "Lifting gear and slings are in good condition", "Safety signs and barricades are in place", "Work area is clean and lit, and exits are clear", "First aid kit and drinking water are available");
    public String getSafetyText() { return safetyChecklist == null || safetyChecklist.isBlank() ? SAFETY : safetyChecklist; }
    public java.util.List<String> safetyItems() {
        return getSafetyText().lines().map(l -> l.replaceAll("\\s+", " ").trim()).filter(l -> !l.isEmpty()).map(l -> l.length() > 180 ? l.substring(0, 180) : l).distinct().limit(60).toList();
    }

    public record GeneralRate(String name, BigDecimal rate) {}
    /** The general labor rates; lines that are not "name = amount" are left out. */
    public java.util.List<GeneralRate> generalRateList() { return parseRates(generalRates); }

    /** Lines of "name = amount"; anything else is skipped. */
    private static java.util.List<GeneralRate> parseRates(String text) {
        java.util.List<GeneralRate> out = new java.util.ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\\R")) {
            int i = line.lastIndexOf('=');
            if (i < 1) continue;
            try {
                BigDecimal r = new BigDecimal(line.substring(i + 1).replaceAll("[₱,\\s]", ""));
                if (r.signum() > 0) out.add(new GeneralRate(line.substring(0, i).trim(), r));
            } catch (NumberFormatException ignore) { }
        }
        return out;
    }
    public int getAuditKeepDays() { return auditKeepDays == null || auditKeepDays < 0 ? 0 : auditKeepDays; }
}
