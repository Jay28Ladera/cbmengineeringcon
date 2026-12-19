package com.asmsi.admin_system.entity;

import jakarta.persistence.*;

/** One person assigned to one step of a workflow (see FlowService.Step). Edited in Users › Edit. */
@Entity
@Table(name = "flow_assignment", uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "step"}))
public class FlowAssignment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "user_id", nullable = false) public Long userId;
    @Column(nullable = false, length = 24) public String step;
    /** Given by their position on the org chart (PositionStepService); empty = ticked by hand in Users. */
    @Column(name = "from_position") public Boolean fromPosition;

    public FlowAssignment() {}
    public FlowAssignment(Long userId, String step) { this.userId = userId; this.step = step; }
}
