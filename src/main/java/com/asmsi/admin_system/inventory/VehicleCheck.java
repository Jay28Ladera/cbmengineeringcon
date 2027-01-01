package com.asmsi.admin_system.inventory;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** One service vehicle checklist (form CBM-CD-024): filled in by the guard or the warehouse when a vehicle leaves or comes back. */
@Entity @Table(name = "inv_vehicle_check", indexes = { @Index(columnList = "tool_id, checked_on"), @Index(columnList = "checked_on") })
public class VehicleCheck {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, length = 30) public String number;
    /** The vehicle, kept in the tools and equipment register. */
    @Column(name = "tool_id", nullable = false) public Long toolId;
    @Column(name = "checked_on", nullable = false) public LocalDate checkedOn;
    /** OUT when it leaves, IN when it comes back. */
    @Column(nullable = false, length = 3) public String direction = "OUT";
    @Column(name = "office_id") public Long officeId;
    @Column(nullable = false, length = 160) public String driver;
    @Column public Integer odometer;
    /** One line per item: OK, BAD or NA, the item, and what is wrong, with tabs between. */
    @Column(nullable = false, length = 4000) public String results;
    @Column(name = "bad_count", nullable = false) public int badCount;
    @Column(length = 1000) public String notes;
    @Basic(fetch = FetchType.LAZY) @Column(name = "driver_sig", columnDefinition = "bytea") public byte[] driverSig;
    @Column(name = "checked_by", nullable = false, length = 160) public String checkedBy;
    @Column(name = "recorded_by_id") public Long recordedById;
    @Column(name = "recorded_at", nullable = false) public LocalDateTime recordedAt = LocalDateTime.now();

    public Long getId() { return id; }
    public boolean isOut() { return "OUT".equals(direction); }
    public record Answer(String result, String item, String note) {
        public String label() { return "OK".equals(result) ? "OK" : "BAD".equals(result) ? "Not OK" : "N/A"; }
    }
    public List<Answer> getAnswers() {
        List<Answer> out = new ArrayList<>();
        results.lines().forEach(l -> { String[] p = l.split("\t", -1); if (p.length >= 2) out.add(new Answer(p[0], p[1], p.length > 2 ? p[2] : "")); });
        return out;
    }
    public List<Answer> getBad() { return getAnswers().stream().filter(a -> "BAD".equals(a.result())).toList(); }
}
