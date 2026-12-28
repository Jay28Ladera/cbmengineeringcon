package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** One evaluation of an employee: a score per criterion, and the overall grade they come to. */
@Entity @Table(name = "hr_evaluation", indexes = @Index(columnList = "employee_id"))
public class EmployeeEvaluation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "employee_id", nullable = false) public Long employeeId;
    @Column(name = "evaluated_on", nullable = false) public LocalDate evaluatedOn;
    /** What it covers, e.g. "2026 second half". */
    @Column(name = "period_label", length = 80) public String periodLabel;
    /** One line per criterion: name|weight|score, as they were on that day. */
    @Column(nullable = false, length = 2000) public String scores;
    /** Overall grade, out of 100. */
    @Column(nullable = false, precision = 5, scale = 2) public BigDecimal grade;
    /** Highest score per criterion: 10. Empty on older records, which were scored 1 to 5. */
    @Column(name = "out_of") public Integer outOf;
    /** The appraisal this came from, when several raters scored it. */
    @Column(name = "appraisal_id") public Long appraisalId;
    @Column(length = 1500) public String strengths;
    @Column(length = 1500) public String improve;
    @Column(length = 1500) public String suggestions;
    @Column(name = "evaluated_by", length = 160) public String evaluatedBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public Long getId() { return id; }

    public int max() { return outOf == null ? 5 : outOf; }
    public record Score(String name, BigDecimal weight, BigDecimal score, int max) {
        public BigDecimal getPoints() { return weight.multiply(score).divide(BigDecimal.valueOf(max), 2, RoundingMode.HALF_UP); }
        public String text() { return score.stripTrailingZeros().toPlainString() + " of " + max; }
    }
    public List<Score> scoreList() {
        List<Score> out = new ArrayList<>();
        for (String l : scores.split("\n")) { String[] p = l.split("\\|"); if (p.length == 3) out.add(new Score(p[0], new BigDecimal(p[1]), new BigDecimal(p[2]), max())); }
        return out;
    }
    public void score(List<Score> list) {
        StringBuilder b = new StringBuilder(); BigDecimal w = BigDecimal.ZERO, p = BigDecimal.ZERO;
        for (Score s : list) {
            b.append(s.name().replaceAll("[|\\r\\n]", " ")).append('|').append(s.weight().toPlainString()).append('|').append(s.score().toPlainString()).append('\n');
            w = w.add(s.weight()); p = p.add(s.weight().multiply(s.score()));
        }
        scores = b.toString();
        grade = w.signum() == 0 ? BigDecimal.ZERO : p.multiply(BigDecimal.valueOf(100)).divide(w.multiply(BigDecimal.valueOf(max())), 2, RoundingMode.HALF_UP);
    }
    /** CBM's rating scale, out of 10. */
    public static String scale(BigDecimal outOf10) {
        double g = outOf10.doubleValue();
        return g >= 9 ? "Outstanding" : g >= 8 ? "Very satisfactory" : g >= 5 ? "Satisfactory" : "Unsatisfactory";
    }
    public static String scaleTone(BigDecimal outOf10) { double g = outOf10.doubleValue(); return g >= 8 ? "status-approved" : g >= 5 ? "status-sent" : "status-rejected"; }
    private BigDecimal tenth() { return grade.movePointLeft(1).setScale(2, RoundingMode.HALF_UP); }
    public String gradeText() { if (max() == 10) return tenth().toPlainString(); return grade.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%"; }
    public String rating() {
        if (max() == 10) return scale(tenth());
        double g = grade.doubleValue();
        return g >= 90 ? "Outstanding" : g >= 80 ? "Very satisfactory" : g >= 70 ? "Satisfactory" : g >= 60 ? "Fair" : "Needs improvement";
    }
    public String tone() { if (max() == 10) return scaleTone(tenth()); double g = grade.doubleValue(); return g >= 80 ? "status-approved" : g >= 70 ? "status-sent" : g >= 60 ? "status-pending" : "status-rejected"; }
}
