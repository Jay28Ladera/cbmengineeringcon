package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.payroll.LeaveService;
import com.asmsi.admin_system.repository.EmployeeRepository;
import com.asmsi.admin_system.repository.OrganizationNodeRepository;
import com.asmsi.admin_system.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.*;

import static com.asmsi.admin_system.service.MailLayout.esc;

/**
 * Emails for leave and overtime: the approvers when one is filed, and the employee when it is decided.
 * An employee gets mail only when their box on the org chart is linked to a portal account.
 */
@Service
public class HrNotices {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy");

    private final EmailService email;
    private final FlowService flows;
    private final EmployeeRepository employees;
    private final OrganizationNodeRepository nodes;
    private final UserRepository users;

    public HrNotices(EmailService email, FlowService flows, EmployeeRepository employees, OrganizationNodeRepository nodes, UserRepository users) {
        this.email = email; this.flows = flows; this.employees = employees; this.nodes = nodes; this.users = users;
    }

    // ---------------------------------------------------------------- leave

    public void leaveFiled(LeaveRequest l, User by) {
        String name = employeeName(l.getEmployeeId());
        String subject = "Leave for approval: " + name + " · " + dates(l);
        String html = "<p><b>" + esc(name) + "</b> filed " + esc(LeaveService.label(l.getKind())) + " for <b>" + esc(dates(l)) + "</b> ("
                + esc(days(l)) + ")" + (by != null && !name.equalsIgnoreCase(nz(by.getName())) ? ", encoded by " + esc(by.getName()) : "") + ".</p>"
                + (blank(l.getReason()) ? "" : quote(l.getReason()))
                + "<p>It counts on the pay sheet once it's approved.</p>";
        toApprovers(FlowService.Step.LEAVE_APPROVE, by, subject, html, "/HR/Leave?show=pending", "Open leave approvals");
    }

    public void leaveDecided(LeaveRequest l, boolean approved, String note, User by) {
        userOf(l.getEmployeeId()).ifPresent(u -> {
            if (by != null && u.getId().equals(by.getId())) return;
            String subject = "Leave " + (approved ? "approved" : "not approved") + ": " + dates(l);
            String html = "<p>Hi " + esc(first(u.getName())) + ",</p><p>Your " + esc(LeaveService.label(l.getKind())) + " for <b>" + esc(dates(l))
                    + "</b> (" + esc(days(l)) + ") was <b>" + (approved ? "approved" : "not approved") + "</b>"
                    + (by == null ? "" : " by " + esc(by.getName())) + ".</p>" + (blank(note) ? "" : quote(note));
            send(u, by, subject, html, "/MyHR", "Open My HR");
        });
    }

    // ---------------------------------------------------------------- overtime

    public void otFiled(OtRequest r, User by) {
        String name = employeeName(r.getEmployeeId());
        String subject = "Overtime for approval: " + name + " · " + day(r);
        String html = "<p><b>" + esc(name) + "</b> has overtime on <b>" + esc(day(r)) + "</b>"
                + (r.getHours() == null ? "" : " (" + esc(r.getHours().stripTrailingZeros().toPlainString()) + " h)")
                + (by != null && !name.equalsIgnoreCase(nz(by.getName())) ? ", encoded by " + esc(by.getName()) : "") + ".</p>"
                + (blank(r.getReason()) ? "" : quote(r.getReason()))
                + "<p>It goes on the time sheet once it's approved.</p>";
        toApprovers(FlowService.Step.OT_APPROVE, by, subject, html, "/HR/OtApprovals?period=" + r.getPeriodId(), "Open overtime approvals");
    }

    /** One email per employee, listing the days decided. */
    public void otDecided(Collection<OtRequest> decided, boolean approved, User by) {
        Map<Long, List<OtRequest>> byEmployee = new LinkedHashMap<>();
        for (OtRequest r : decided) byEmployee.computeIfAbsent(r.getEmployeeId(), k -> new ArrayList<>()).add(r);
        byEmployee.forEach((emp, list) -> userOf(emp).ifPresent(u -> {
            if (by != null && u.getId().equals(by.getId())) return;
            list.sort(Comparator.comparing(OtRequest::getWorkDate));
            StringBuilder rows = new StringBuilder("<ul>");
            for (OtRequest r : list) rows.append("<li>").append(esc(day(r)))
                    .append(r.getHours() == null ? "" : " · " + esc(r.getHours().stripTrailingZeros().toPlainString()) + " h").append("</li>");
            rows.append("</ul>");
            String subject = "Overtime " + (approved ? "approved" : "not approved") + (list.size() == 1 ? ": " + day(list.get(0)) : " (" + list.size() + " days)");
            String html = "<p>Hi " + esc(first(u.getName())) + ",</p><p>Your overtime was <b>" + (approved ? "approved" : "not approved") + "</b>"
                    + (by == null ? "" : " by " + esc(by.getName())) + ":</p>" + rows
                    + (approved ? "<p>It is now on your time sheet.</p>" : "");
            send(u, by, subject, html, "/MyHR", "Open My HR");
        }));
    }

    // ---------------------------------------------------------------- helpers

    private void toApprovers(FlowService.Step step, User by, String subject, String html, String path, String button) {
        for (User a : flows.people(step)) {
            if (by != null && a.getId().equals(by.getId())) continue;
            send(a, by, subject, "<p>Hi " + esc(first(a.getName())) + ",</p>" + html, path, button);
        }
    }

    private void send(User to, User by, String subject, String html, String path, String button) {
        if (to == null || blank(to.getEmail())) return;
        String link = email.link(path);
        email.sendHtml(to.getEmail(), null, by == null ? null : by.getEmail(), subject, MailLayout.page(html, link, button),
                subject + "\n\n" + html.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim() + "\n\n" + link);
    }

    /** The portal account of an employee: through their box on the org chart. */
    private Optional<User> userOf(Long employeeId) {
        if (employeeId == null) return Optional.empty();
        return employees.findById(employeeId)
                .map(Employee::getOrgNodeId).flatMap(nodes::findById)
                .map(OrganizationNode::getAccountUserId).flatMap(users::findById)
                .filter(u -> !blank(u.getEmail()));
    }

    private String employeeName(Long employeeId) {
        return employeeId == null ? "An employee" : employees.findById(employeeId).map(Employee::getFullName).filter(n -> !blank(n)).orElse("An employee");
    }

    private static String dates(LeaveRequest l) {
        String a = l.getStartDate() == null ? "" : DAY.format(l.getStartDate());
        if (l.getEndDate() == null || l.getEndDate().equals(l.getStartDate())) return a;
        return a + " to " + DAY.format(l.getEndDate());
    }
    private static String days(LeaveRequest l) {
        if (Boolean.TRUE.equals(l.getHalfDay())) return "half day";
        String d = l.getDays() == null ? "0" : l.getDays().stripTrailingZeros().toPlainString();
        return d + ("1".equals(d) ? " day" : " days");
    }
    private static String day(OtRequest r) { return r.getWorkDate() == null ? "" : DAY.format(r.getWorkDate()); }
    private static String quote(String s) {
        return "<blockquote style='margin:12px 0;padding:10px 14px;border-left:3px solid #c8102e;background:#f7f8fa'>" + esc(s).replace("\n", "<br>") + "</blockquote>";
    }
    private static String first(String name) { return blank(name) ? "there" : name.trim().split("\\s+")[0]; }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String nz(String s) { return s == null ? "" : s; }
}
