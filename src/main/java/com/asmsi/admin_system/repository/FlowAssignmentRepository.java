package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.FlowAssignment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FlowAssignmentRepository extends JpaRepository<FlowAssignment, Long> {
    List<FlowAssignment> findByStep(String step);
    List<FlowAssignment> findByUserId(Long userId);

    /**
     * Counts for the sidebar's Approvals link, in one round trip: [0] quotations not checked yet,
     * [1] material requests waiting, [2] OT waiting, [3] leave waiting, [4] material requests for final approval,
     * [5] to [7] loans waiting for the PM, OM and CEO, [8] and [9] billing requests waiting for the PM and OM.
     */
    @org.springframework.data.jpa.repository.Query(value = "select "
            + "(select count(*) from quotations q left join quotation_signoff s on s.quotation_id = q.id where q.status = 'FOR_APPROVAL' and s.checked_at is null), "
            + "(select count(*) from pur_material_request where status = 'PENDING'), "
            + "(select count(*) from hr_ot_request where status = 'PENDING'), "
            + "(select count(*) from hr_leave_request where status = 'PENDING'), "
            + "(select count(*) from pur_material_request where status = 'CHECKED'), "
            + "(select count(*) from hr_deduction_plan where approval_status = 'WAIT_PM'), "
            + "(select count(*) from hr_deduction_plan where approval_status = 'WAIT_OM'), "
            + "(select count(*) from hr_deduction_plan where approval_status = 'WAIT_CEO'), "
            + "(select count(*) from acc_billing_request where status = 'WAIT_PM'), "
            + "(select count(*) from acc_billing_request where status = 'WAIT_OM')", nativeQuery = true)
    List<Object[]> waitingCounts();
}
