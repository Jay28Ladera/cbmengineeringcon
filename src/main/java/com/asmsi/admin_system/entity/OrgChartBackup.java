package com.asmsi.admin_system.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** A whole organizational chart as it was before it was replaced, so it can be put back. */
@Entity
@Table(name = "org_chart_backup")
public class OrgChartBackup {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "saved_at")
    private LocalDateTime savedAt;

    @Column(name = "saved_by", length = 160)
    private String savedBy;

    @Column(name = "box_count")
    private Integer boxes;

    /** Boxes with a name on them. */
    @Column(name = "people_count")
    private Integer people;

    /** The boxes and dotted lines, as JSON. */
    @Column(columnDefinition = "text")
    private String data;

    public OrgChartBackup() {}
    public OrgChartBackup(String savedBy, int boxes, int people, String data) {
        this.savedAt = LocalDateTime.now(); this.savedBy = savedBy; this.boxes = boxes; this.people = people; this.data = data;
    }
    public Long getId() { return id; }
    public LocalDateTime getSavedAt() { return savedAt; }
    public String getSavedBy() { return savedBy; }
    public Integer getBoxes() { return boxes; }
    public Integer getPeople() { return people; }
    public String getData() { return data; }
}
