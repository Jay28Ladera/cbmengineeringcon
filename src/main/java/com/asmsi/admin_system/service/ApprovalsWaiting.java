package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.FlowAssignmentRepository;
import com.asmsi.admin_system.repository.QuotationRepository;
import com.asmsi.admin_system.service.FlowService.Step;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.stream.Collectors;

/** How many things wait for one person's approval: for the sidebar "Approvals" link and the notification bell. */
@Service
public class ApprovalsWaiting {

    /** The person's steps in the approval flows, whether they approve anything, and how many wait for them. */
    public record Count(Set<String> myFlow, boolean approver, long waiting) {}

    private final QuotationRepository quotations;
    private final FlowService flows;
    private final FlowAssignmentRepository flowCounts;
    private final JobSites sites;

    public ApprovalsWaiting(QuotationRepository quotations, FlowService flows, FlowAssignmentRepository flowCounts, JobSites sites) {
        this.quotations = quotations; this.flows = flows; this.flowCounts = flowCounts; this.sites = sites;
    }

    public Count of(User user) {
        String role = user.getRole() == null || user.getRole().isBlank() ? "user" : user.getRole();
        Object[] c = quotations.approvalCounts(user.getId()).get(0);
        long[] n = new long[c.length];
        for (int i = 0; i < c.length; i++) n[i] = ((Number) c[i]).longValue();
        boolean admin = AccessService.isAdminRole(role);
        boolean quoteApprover = n[2] > 0 || (n[1] == 0 && admin);
        var mine = flows.stepsOf(user);
        Object[] w = flowCounts.waitingCounts().get(0);
        boolean checks = mine.contains(Step.QUOTE_CHECK);
        long unchecked = flows.assigned(Step.QUOTE_CHECK) ? ((Number) w[0]).longValue() : 0;
        long waiting = (quoteApprover ? n[0] - unchecked : 0) + (checks ? unchecked : 0);
        boolean signer = checks;
        if (mine.contains(Step.MRF_APPROVE)) { signer = true; waiting += ((Number) w[1]).longValue(); }
        if (mine.contains(Step.OT_APPROVE)) { signer = true; waiting += ((Number) w[2]).longValue(); }
        if (mine.contains(Step.LEAVE_APPROVE)) { signer = true; waiting += ((Number) w[3]).longValue(); }
        Step[] more = {Step.MRF_FINAL, Step.LOAN_PM, Step.LOAN_OM, Step.LOAN_CEO, Step.BILLREQ_PM, Step.BILLREQ_OM};
        for (int i = 0; i < more.length; i++) if (mine.contains(more[i])) {
            signer = true;
            long c1 = ((Number) w[4 + i]).longValue();
            waiting += more[i] == Step.BILLREQ_PM && c1 > 0 ? sites.waitingFor(user) : c1; // only the jobs at their location
        }
        for (int step = 0; step < 3; step++) {
            boolean signs = n[9 + step] > 0 || (n[6 + step] == 0 && admin);
            if (signs) { signer = true; waiting += n[3 + step]; }
        }
        boolean pays = n[14] > 0 || (n[13] == 0 && admin);
        if (pays) { signer = true; waiting += n[12]; }
        if (flows.assigned(Step.BILLING_APPROVE) ? mine.contains(Step.BILLING_APPROVE) : pays) { signer = true; waiting += n[15]; }
        return new Count(mine.stream().map(Enum::name).collect(Collectors.toSet()), quoteApprover || signer, waiting);
    }
}
