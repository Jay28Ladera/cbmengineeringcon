package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** One evaluation of an employee: a score of 1 to 5 per criterion, and the overall grade they come to. */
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
    @Column(length = 1500) public String strengths;
    @Column(length = 1500) public String improve;
    @Column(length = 1500) public String suggestions;
    @Column(name = "evaluated_by", length = 160) public String evaluatedBy;
    @Column(name = "created_at") public LocalDateTime createdAt = LocalDateTime.now();
    public Long getId() { return id; }

    public record Score(String name, BigDecimal weight, int score) {
        public BigDecimal getPoints() { return weight.multiply(BigDecimal.valueOf(score)).divide(BigDecimal.valueOf(5), 2, RoundingMode.HALF_UP); }
    }
    public List<Score> scoreList() {
        List<Score> out = new ArrayList<>();
        for (String l : scores.split("\n")) { String[] p = l.split("\\|"); if (p.length == 3) out.add(new Score(p[0], new BigDecimal(p[1]), Integer.parseInt(p[2]))); }
        return out;
    }
    public void score(List<Score> list) {
        StringBuilder b = new StringBuilder(); BigDecimal w = BigDecimal.ZERO, p = BigDecimal.ZERO;
        for (Score s : list) {
            b.append(s.name().replaceAll("[|\\r\\n]", " ")).append('|').append(s.weight().toPlainString()).append('|').append(s.score()).append('\n');
            w = w.add(s.weight()); p = p.add(s.weight().multiply(BigDecimal.valueOf(s.score())));
        }
        scores = b.toString();
        grade = w.signum() == 0 ? BigDecimal.ZERO : p.multiply(BigDecimal.valueOf(20)).divide(w, 2, RoundingMode.HALF_UP);
    }
    public String gradeText() { return grade.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%"; }
    public String rating() {
        double g = grade.doubleValue();
        return g >= 90 ? "Outstanding" : g >= 80 ? "Very satisfactory" : g >= 70 ? "Satisfactory" : g >= 60 ? "Fair" : "Needs improvement";
    }
    public String tone() { double g = grade.doubleValue(); return g >= 80 ? "status-approved" : g >= 70 ? "status-sent" : g >= 60 ? "status-pending" : "status-rejected"; }
}
