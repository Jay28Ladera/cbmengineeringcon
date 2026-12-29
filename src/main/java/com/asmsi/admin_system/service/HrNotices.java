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
 * Emails for leave, overtime, loans and cash advances: the approvers when one is filed, and the employee when it is decided.
 * An employee gets mail at their portal account or the address on their org chart box, and for a leave, loan or cash advance
 * from the request form, also at the address they typed there. Everyone with an account sees the same message in their bell.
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
                + (blank(l.getReason()) ? "" : quote(l.getReason())) + concerns(l)
                + "<p>It counts on the pay sheet once it's approved.</p>";
        toApprovers(FlowService.Step.LEAVE_APPROVE, by, subject, html, "/HR/Leave?show=pending", "Open leave approvals");
    }

    /** Returns what to tell the approver about the email, see {@link #toEmployee}. */
    public String leaveDecided(LeaveRequest l, boolean approved, String note, User by) {
        return toEmployee(l.getEmployeeId(), l.contactEmail, by, "Leave " + (approved ? "approved" : "not approved") + ": " + dates(l),
                "<p>Your " + esc(LeaveService.label(l.getKind())) + " for <b>" + esc(dates(l)) + "</b> (" + esc(days(l)) + ") was <b>"
                        + (approved ? "approved" + (l.isPaid() ? "" : " without pay") : "not approved") + "</b>" + (by == null ? "" : " by " + esc(by.getName())) + ".</p>"
                        + (blank(note) ? "" : quote(note)));
    }

    /** Sent on the request form, where no login is needed: the employee hears about it, also when someone else used their ID. */
    public void received(LeaveRequest l) {
        toEmployee(l.getEmployeeId(), l.contactEmail, null, "Leave filed: " + dates(l), "<p>We received your " + esc(LeaveService.label(l.getKind())) + " for <b>" + esc(dates(l))
                + "</b> (" + esc(days(l)) + "). You will get another email when it is decided.</p>" + NOT_YOU);
    }
    public void received(DeductionPlan d) {
        toEmployee(d.getEmployeeId(), d.contactEmail, null, what(d) + " request received", "<p>We received your request for a " + what(d).toLowerCase() + " of <b>" + peso(d.getTotalAmount())
                + "</b>. The Project Manager, the Operations Manager and the CEO have to approve it. You will get another email when it is decided.</p>" + NOT_YOU);
    }
    public void received(OtRequest r) {
        toEmployee(r.getEmployeeId(), r.contactEmail, null, "Overtime filed: " + day(r), "<p>We received your overtime for <b>" + esc(day(r)) + "</b> (" + esc(plain(r.getHours()))
                + " h). It is paid once it is approved. You will get another email when it is decided.</p>" + NOT_YOU);
    }
    private static final String NOT_YOU = "<p>If you did not send this, tell HR right away.</p>";

    /** What the approver should look at: filed late, or more days than are left. */
    private String concerns(LeaveRequest l) {
        List<String> out = new ArrayList<>();
        Long ahead = LeaveService.shortNotice(l);
        if (ahead != null) out.add("Short notice: filed " + ahead + (ahead == 1 ? " day" : " days") + " ahead.");
        if (l.isPaid()) {
            LeaveService.Balance b = leaves.balance(l.getEmployeeId(), l.getStartDate().getYear(), l.getKind());
            if (b.credits().signum() > 0) out.add(plain(b.getLeft()) + " of " + plain(b.credits()) + " days left in " + l.getStartDate().getYear()
                    + (l.getDays().compareTo(b.getLeft()) > 0 ? ", so this goes over by " + plain(l.getDays().subtract(b.getLeft().max(java.math.BigDecimal.ZERO))) : "") + ".");
        }
        return out.isEmpty() ? "" : "<p style='color:#b3121a'><b>" + esc(String.join(" ", out)) + "</b></p>";
    }
    private static String plain(java.math.BigDecimal v) { return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString(); }

    @org.springframework.beans.factory.annotation.Autowired private LeaveService leaves;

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

    /** One email per employee, listing the days decided. Returns what to tell the approver about the emails, see {@link #toEmployee}. */
    public String otDecided(Collection<OtRequest> decided, boolean approved, User by) {
        Map<Long, List<OtRequest>> byEmployee = new LinkedHashMap<>();
        for (OtRequest r : decided) byEmployee.computeIfAbsent(r.getEmployeeId(), k -> new ArrayList<>()).add(r);
        List<String> told = new ArrayList<>();
        byEmployee.forEach((emp, list) -> {
            list.sort(Comparator.comparing(OtRequest::getWorkDate));
            StringBuilder rows = new StringBuilder("<ul>");
            for (OtRequest r : list) rows.append("<li>").append(esc(day(r)))
                    .append(r.getHours() == null ? "" : " · " + esc(r.getHours().stripTrailingZeros().toPlainString()) + " h").append("</li>");
            rows.append("</ul>");
            String subject = "Overtime " + (approved ? "approved" : "not approved") + (list.size() == 1 ? ": " + day(list.get(0)) : " (" + list.size() + " days)");
            String html = "<p>Your overtime was <b>" + (approved ? "approved" : "not approved") + "</b>"
                    + (by == null ? "" : " by " + esc(by.getName())) + ":</p>" + rows
                    + (approved ? "<p>It is now on your time sheet.</p>" : "");
            String typed = list.stream().map(r -> r.contactEmail).filter(a -> !blank(a)).reduce((a, b) -> b).orElse(null);
            told.add(toEmployee(emp, typed, by, subject, html));
        });
        if (told.size() < 2) return String.join("", told);
        List<String> none = told.stream().filter(t -> t.startsWith(" No email")).toList();
        return none.isEmpty() ? " Each employee gets an email." : " The others get an email." .repeat(none.size() < told.size() ? 1 : 0) + String.join("", none);
    }

    // ---------------------------------------------------------------- loans and cash advances

    @org.springframework.beans.factory.annotation.Autowired private NoticeService bell;

    private static String what(DeductionPlan d) { return "CASH_ADVANCE".equals(d.getKind()) ? "Cash advance" : "Loan"; }
    private static String peso(java.math.BigDecimal v) { return "₱" + String.format("%,.2f", v == null ? java.math.BigDecimal.ZERO : v); }

    public void loanStep(DeductionPlan d, FlowService.Step step, User by) {
        String name = employeeName(d.getEmployeeId());
        toApprovers(step, by, what(d) + " for approval: " + name + " · " + peso(d.getTotalAmount()),
                "<p><b>" + esc(name) + "</b> asks for a " + what(d).toLowerCase() + " of <b>" + peso(d.getTotalAmount()) + "</b>, paid back "
                        + peso(d.getPerCutoff()) + " every cut-off from " + DAY.format(d.getStartDate()) + ".</p>" + (blank(d.getDescription()) ? "" : quote(d.getDescription())),
                "/HR/Loans", "Open loans");
    }

    public String loanApproved(DeductionPlan d, User by) {
        String name = employeeName(d.getEmployeeId());
        for (User u : bell.peopleOf(AccessModule.HR)) if (by == null || !u.getId().equals(by.getId()))
            send(u, by, what(d) + " approved, ready to release: " + name + " · " + peso(d.getTotalAmount()),
                    "<p>Hi " + esc(first(u.getName())) + ",</p><p>The " + what(d).toLowerCase() + " of <b>" + esc(name) + "</b> for <b>" + peso(d.getTotalAmount()) + "</b> has all its approvals. HR can release it now.</p>", "/HR/Loans", "Open loans");
        return toEmployee(d.getEmployeeId(), d.contactEmail, by, what(d) + " approved: " + peso(d.getTotalAmount()), "<p>Your " + what(d).toLowerCase() + " of <b>" + peso(d.getTotalAmount()) + "</b> was <b>approved</b>. HR will tell you when to get it.</p>");
    }

    public String loanReturned(DeductionPlan d, User by) {
        bell.toModule(AccessModule.HR, by, "loan", what(d) + " not approved", employeeName(d.getEmployeeId()) + " · " + d.returnNote, "/HR/Loans");
        return toEmployee(d.getEmployeeId(), d.contactEmail, by, what(d) + " not approved", "<p>Your request for a " + what(d).toLowerCase() + " of <b>" + peso(d.getTotalAmount()) + "</b> was <b>not approved</b>. Please ask HR about it.</p>");
    }

    public String loanReleased(DeductionPlan d, User by) {
        return toEmployee(d.getEmployeeId(), d.contactEmail, by, what(d) + " released: " + peso(d.getTotalAmount()), "<p>Your " + what(d).toLowerCase() + " of <b>" + peso(d.getTotalAmount())
                + "</b> was released on " + DAY.format(d.releasedOn) + ". " + peso(d.getPerCutoff()) + " is deducted every cut-off from " + DAY.format(d.getStartDate()) + " until it is paid.</p>");
    }

    // ---------------------------------------------------------------- helpers

    private void toApprovers(FlowService.Step step, User by, String subject, String html, String path, String button) {
        for (User a : flows.people(step)) {
            if (by != null && a.getId().equals(by.getId())) continue;
            send(a, by, subject, "<p>Hi " + esc(first(a.getName())) + ",</p>" + html, path, button);
        }
    }

    private void send(User to, User by, String subject, String html, String path, String button) {
        if (to != null && !blank(to.getEmail())) mail(to.getEmail(), by, subject, html, path, button);
    }

    private void mail(String to, User by, String subject, String html, String path, String button) {
        String link = email.link(path);
        email.sendHtml(to.trim(), null, by == null ? null : by.getEmail(), subject, MailLayout.page(html, link, button),
                subject + "\n\n" + html.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim() + "\n\n" + link);
    }

    /**
     * To the employee: their account (or the address on their org chart box), and the address typed on the request form.
     * Also when they decided it themselves, so there is always an email. Returns a sentence for the person who decided:
     * where the email goes, or that the employee has no address.
     */
    private String toEmployee(Long employeeId, String typed, User by, String subject, String html) {
        User u = userOf(employeeId).orElse(null);
        String own = u != null ? u.getEmail() : employees.findById(employeeId).map(Employee::getOrgNodeId).flatMap(nodes::findById).map(OrganizationNode::getEmailAddress).orElse(null);
        String hi = "<p>Hi " + esc(u != null ? first(u.getName()) : employeeName(employeeId)) + ",</p>";
        if (!blank(own)) mail(own, by, subject, hi + html, u != null ? "/MyHR" : "/employee-requests", u != null ? "Open My HR" : "Open the request form");
        if (!blank(typed) && !typed.trim().equalsIgnoreCase(nz(own).trim())) mail(typed, by, subject, hi + html, "/employee-requests", "Open the request form");
        else typed = null;
        String to = String.join(" and ", java.util.stream.Stream.of(own, typed).filter(a -> !blank(a)).map(String::trim).toList());
        return to.isEmpty() ? " No email was sent: " + employeeName(employeeId) + " has no email address. Add one to their box on the org chart." : " An email goes to " + to + ".";
    }

    /** A paper for one employee: email to their account or org chart address, and the bell when they have an account. Returns what to tell HR. */
    public String personal(Long employeeId, User by, String subject, String html, String path, String button) {
        User u = userOf(employeeId).orElse(null);
        String to = u != null ? u.getEmail() : employees.findById(employeeId).map(Employee::getOrgNodeId).flatMap(nodes::findById).map(OrganizationNode::getEmailAddress).orElse(null);
        if (blank(to)) return " No email was sent: " + employeeName(employeeId) + " has no email address. Let them sign on your screen, or print it.";
        mail(to, by, subject, "<p>Hi " + esc(u != null ? first(u.getName()) : employeeName(employeeId)) + ",</p>" + html, path, button);
        return " An email goes to " + to.trim() + ".";
    }
    /** Only the bell. False when the employee has no account. */
    public boolean bellOnly(Long employeeId, String title, String body, String path) {
        User u = userOf(employeeId).orElse(null);
        if (u == null) return false;
        bell.add(u.getId(), "INFO", title, body, path);
        return true;
    }
    static String date(java.time.LocalDate d) { return d == null ? "" : DAY.format(d); }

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
