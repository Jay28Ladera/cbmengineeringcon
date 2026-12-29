package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.payroll.AttendanceService;
import com.asmsi.admin_system.payroll.LeaveService;
import com.asmsi.admin_system.payroll.PayrollService;
import com.asmsi.admin_system.repository.*;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.asmsi.admin_system.controller.HrEmployeeController.*;

/**
 * HR › Leave and HR › Overtime. HR encodes the employees' forms (or employees file online under My HR);
 * the people set in Users approve: HR itself can't. Credits and leave types are admin-only (see AccessInterceptor).
 */
@Controller
@RequestMapping("/HR")
public class HrLeaveController {

    public record LeaveRow(LeaveRequest leave, Employee employee, String kindLabel, BigDecimal left) {
        /** Days ahead it was filed, when that is less than the leave type asks for. */
        public Long getShortNotice() { return leave.isPending() || leave.isApproved() ? LeaveService.shortNotice(leave) : null; }
        /** Days past what the employee has left, for a pending paid leave. Null when it fits or the kind has no limit. */
        public BigDecimal getOver() {
            if (left == null || !leave.isPending() || !leave.isPaid()) return null;
            BigDecimal o = leave.getDays().subtract(left.max(BigDecimal.ZERO));
            return o.signum() > 0 ? o : null;
        }
        public boolean isCertificateNeeded() { return leave.isPaid() && LeaveService.needsCertificate(leave.getKind()); }
    }
    public record CreditRow(Employee employee, Map<String, BigDecimal> credits, Map<String, BigDecimal> used) {
        /** Set for this employee; null when they follow the leave type's days per year. */
        public BigDecimal own(String k) { return credits.get(k); }
        public BigDecimal credit(String k) { return credits.getOrDefault(k, LeaveService.standardDays(k)); }
        public BigDecimal usedOf(String k) { return used.getOrDefault(k, BigDecimal.ZERO); }
        public BigDecimal left(String k) { return credit(k).subtract(usedOf(k)); }
    }
    @org.springframework.beans.factory.annotation.Autowired
    private com.asmsi.admin_system.service.FlowService flows;
    private static com.asmsi.admin_system.entity.User me() {
        var a = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getPrincipal() instanceof com.asmsi.admin_system.entity.User u ? u : null;
    }
    private boolean approvesLeave() { return flows.canOrAdmin(me(), com.asmsi.admin_system.service.FlowService.Step.LEAVE_APPROVE); }
    private boolean approvesOt() { return flows.canOrAdmin(me(), com.asmsi.admin_system.service.FlowService.Step.OT_APPROVE); }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.HrNotices notices;

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.AttachmentService files;

    public record OtRow(OtRequest ot, Employee employee) {}

    private final LeaveService leave;
    private final LeaveRequestRepository requests;
    private final EmployeeRepository employees;
    private final PayrollPeriodRepository periods;
    private final PayrollService payroll;
    private final AttendanceService attendance;
    private final OtRequestRepository otRequests;

    public HrLeaveController(LeaveService leave, LeaveRequestRepository requests, EmployeeRepository employees,
                             PayrollPeriodRepository periods, PayrollService payroll, AttendanceService attendance,
                             OtRequestRepository otRequests) {
        this.leave = leave; this.requests = requests; this.employees = employees; this.periods = periods;
        this.payroll = payroll; this.attendance = attendance; this.otRequests = otRequests;
    }

    // ================================================================ Leave

    @GetMapping("/Leave")
    @Transactional(readOnly = true)
    public String leavePage(@RequestParam(required = false) Integer year,
                            @RequestParam(defaultValue = "all") String show, @RequestParam(required = false) String page,
                            jakarta.servlet.http.HttpServletRequest request, Model model) {
        int y = year == null ? LocalDate.now().getYear() : year;
        Map<Long, Employee> emp = new HashMap<>();
        for (Employee e : employees.findAll()) emp.put(e.getId(), e);

        List<LeaveRow> rows = new ArrayList<>();
        // what waits for approval is listed whatever its year: a January leave is often filed in December
        boolean waiting = "pending".equals(show);
        List<LeaveRequest> near = requests.overlapping(LocalDate.of(y - 1, 1, 1), LocalDate.of(y + 1, 12, 31));
        for (LeaveRequest l : near) {
            if (waiting ? !l.isPending() : l.getEndDate().getYear() < y || l.getStartDate().getYear() > y) continue;
            BigDecimal left = null;
            if (l.isPending()) { LeaveService.Balance b = leave.balance(l.getEmployeeId(), l.getStartDate().getYear(), l.getKind()); if (b.credits().signum() > 0) left = b.getLeft(); }
            rows.add(new LeaveRow(l, emp.get(l.getEmployeeId()), LeaveService.label(l.getKind()), left));
        }
        List<Employee> active = new ArrayList<>();
        for (Employee e : payroll.sorted(emp.values())) if (e.isActive()) active.add(e);

        Map<Long, Map<String, BigDecimal>> credits = leave.creditsFor(y), used = leave.usedFor(y);
        List<CreditRow> creditRows = new ArrayList<>();
        for (Employee e : active) creditRows.add(new CreditRow(e, credits.getOrDefault(e.getId(), Map.of()), used.getOrDefault(e.getId(), Map.of())));

        List<String> creditKinds = new ArrayList<>();
        Map<String, String> labels = new LinkedHashMap<>();
        for (LeaveKind k : LeaveService.allKinds()) { labels.put(k.code, k.label); if (k.usesCredits && k.active) creditKinds.add(k.code); }
        model.addAttribute("canApprove", approvesLeave());
        model.addAttribute("approverNames", flows.names(com.asmsi.admin_system.service.FlowService.Step.LEAVE_APPROVE));
        model.addAttribute("kindRows", LeaveService.allKinds());
        model.addAttribute("kindLabels", labels);

        model.addAttribute("year", y);
        model.addAttribute("show", show);
        var pager = com.asmsi.admin_system.service.Pager.of(request, page, rows.size());
        model.addAttribute("pager", pager);
        List<LeaveRow> shown = pager.slice(rows);
        model.addAttribute("rows", shown);
        model.addAttribute("certificates", files.counts("LEAVE", shown.stream().map(r -> r.leave().getId()).toList()));
        model.addAttribute("filingRules", LeaveService.filingRules());
        model.addAttribute("filingJson", leave.filingJson(null));
        model.addAttribute("pendingCount", near.stream().filter(LeaveRequest::isPending).count());
        model.addAttribute("employees", active);
        model.addAttribute("kinds", LeaveService.activeKinds());
        model.addAttribute("creditKinds", creditKinds);
        model.addAttribute("creditRows", creditRows);
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("activePage", "leave");
        return "hr-leave";
    }

    @PostMapping("/Leave")
    public String file(@RequestParam(required = false) Long employeeId, @RequestParam(defaultValue = "SIL") String kind,
                       @RequestParam(required = false) String startDate, @RequestParam(required = false) String endDate,
                       @RequestParam(defaultValue = "false") boolean halfDay, @RequestParam(required = false) String reason,
                       RedirectAttributes redirect) {
        try {
            if (employeeId == null) throw new IllegalArgumentException("Choose the employee.");
            LeaveRequest l = leave.file(employeeId, kind, parseDate(startDate), parseDate(endDate), halfDay, reason, currentUser());
            notices.leaveFiled(l, me());
            redirect.addFlashAttribute("success", "Leave filed (" + l.getDays().stripTrailingZeros().toPlainString()
                    + " day(s)). It counts on the pay sheet once it's approved.");
            return "redirect:/HR/Leave?year=" + l.getStartDate().getYear();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
            return "redirect:/HR/Leave";
        }
    }

    @PostMapping("/Leave/{id}/approve")
    public String approve(@PathVariable Long id, @RequestParam(required = false) String note, @RequestParam(defaultValue = "false") boolean withoutPay, RedirectAttributes redirect) {
        return decide(id, true, withoutPay, note, redirect);
    }

    @PostMapping("/Leave/{id}/reject")
    public String reject(@PathVariable Long id, @RequestParam(required = false) String note, RedirectAttributes redirect) {
        return decide(id, false, false, note, redirect);
    }

    private String decide(Long id, boolean approve, boolean withoutPay, String note, RedirectAttributes redirect) {
        LeaveRequest l = requests.findById(id).orElse(null);
        if (l == null) return "redirect:/HR/Leave";
        try {
            if (!approve && blank(note)) throw new IllegalArgumentException("Write the reason, so the employee knows why.");
            leave.decide(l, approve, withoutPay, note, currentUser());
            String mailed = notices.leaveDecided(l, approve, note, me());
            redirect.addFlashAttribute("success", (approve ? (l.isPaid() ? "Leave approved. It now counts on the pay sheet." : "Leave approved without pay.") : "Leave rejected.") + mailed);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/HR/Leave?year=" + l.getStartDate().getYear();
    }

    @PostMapping("/Leave/{id}/cancel")
    public String cancel(@PathVariable Long id, RedirectAttributes redirect) {
        LeaveRequest l = requests.findById(id).orElse(null);
        if (l == null) return "redirect:/HR/Leave";
        try {
            if (l.isApproved() && !approvesLeave()) throw new IllegalStateException("Only the person who approves leave can cancel an approved one.");
            boolean locked = false;
            for (PayrollPeriod p : periods.findAllByOrderByStartDateDesc())
                if (p.isLocked() && !p.getEndDate().isBefore(l.getStartDate()) && !p.getStartDate().isAfter(l.getEndDate())) { locked = true; break; }
            leave.cancel(l, currentUser(), l.isApproved() && locked);
            redirect.addFlashAttribute("success", "Leave cancelled.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/HR/Leave?year=" + l.getStartDate().getYear();
    }

    @PostMapping("/Leave/credits")
    public String saveCredits(@RequestParam Long employeeId, @RequestParam Integer year,
                              @RequestParam Map<String, String> form, RedirectAttributes redirect) {
        Map<String, BigDecimal> days = new HashMap<>();
        for (LeaveKind kind : LeaveService.allKinds()) {
            String k = kind.code;
            String v = form.get("c_" + k);
            if (v == null || v.isBlank()) continue;
            try { days.put(k, new BigDecimal(v.trim())); } catch (NumberFormatException ex) { /* ignore */ }
        }
        try {
            leave.setCredits(employeeId, year, days);
            redirect.addFlashAttribute("success", "Leave credits saved.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/HR/Leave?year=" + year + "#credits";
    }

    @PostMapping("/Leave/credits/give-all")
    public String giveAll(@RequestParam Integer year, @RequestParam(defaultValue = "SIL") String kind,
                          @RequestParam(defaultValue = "5") BigDecimal days, RedirectAttributes redirect) {
        if (!LeaveService.isCreditKind(kind)) {
            redirect.addFlashAttribute("error", "Choose a leave type that uses credits.");
        } else if (days.signum() <= 0 || days.compareTo(BigDecimal.valueOf(366)) > 0) {
            redirect.addFlashAttribute("error", "Enter between 0.5 and 366 days.");
        } else {
            int n = leave.giveToAll(year, kind, days);
            String label = LeaveService.label(kind).toLowerCase();
            redirect.addFlashAttribute("success", n == 0 ? "Everyone already has " + label + " credits for " + year + "."
                    : "Gave " + days.stripTrailingZeros().toPlainString() + " days of " + label + " to " + n + " employee(s) for " + year + ".");
        }
        return "redirect:/HR/Leave?year=" + year + "#credits";
    }

    @PostMapping("/Leave/kinds")
    public String saveKind(@RequestParam(required = false) String code, @RequestParam(required = false) String label,
                           @RequestParam(defaultValue = "false") boolean paid, @RequestParam(defaultValue = "false") boolean usesCredits,
                           @RequestParam(required = false) BigDecimal daysPerYear, @RequestParam(defaultValue = "false") boolean active,
                           @RequestParam(required = false) Integer noticeDays, @RequestParam(defaultValue = "false") boolean needsCertificate,
                           RedirectAttributes redirect) {
        try {
            leave.saveKind(code, label, paid, usesCredits, daysPerYear, active, noticeDays, needsCertificate);
            redirect.addFlashAttribute("success", "Leave type saved. Leave already filed keeps what it was filed with.");
        } catch (IllegalArgumentException ex) { redirect.addFlashAttribute("error", ex.getMessage()); }
        return "redirect:/HR/Leave#kinds";
    }

    // ================================================================ OT approvals

    @GetMapping("/OtApprovals")
    @Transactional(readOnly = true)
    public String otPage(@RequestParam(required = false) Long period, @RequestParam(required = false) String page,
                         jakarta.servlet.http.HttpServletRequest request, Model model) {
        List<PayrollPeriod> list = periods.findAllByOrderByStartDateDesc();
        PayrollPeriod p = null;
        if (period != null) p = list.stream().filter(x -> x.getId().equals(period)).findFirst().orElse(null);
        if (p == null) p = list.stream().filter(x -> !x.isLocked()).findFirst().orElse(list.isEmpty() ? null : list.get(0));

        Map<Long, Long> pendingBy = new HashMap<>();
        for (PayrollPeriod x : list) pendingBy.put(x.getId(), 0L);
        for (Object[] r : otRequests.countByPeriodForStatus("PENDING")) pendingBy.put((Long) r[0], ((Number) r[1]).longValue()); // one query, not one per period

        List<OtRow> rows = new ArrayList<>();
        BigDecimal pendingHours = BigDecimal.ZERO, approvedHours = BigDecimal.ZERO;
        if (p != null) {
            Map<Long, Employee> emp = new HashMap<>();
            for (Employee e : employees.findAll()) emp.put(e.getId(), e);
            for (OtRequest r : otRequests.findByPeriodIdOrderByWorkDateAscEmployeeIdAsc(p.getId())) {
                rows.add(new OtRow(r, emp.get(r.getEmployeeId())));
                if (r.isPending()) pendingHours = pendingHours.add(r.getHours());
                else if ("APPROVED".equals(r.getStatus())) approvedHours = approvedHours.add(r.getHours());
            }
        }
        model.addAttribute("periods", list);
        model.addAttribute("period", p);
        model.addAttribute("pendingBy", pendingBy);
        // a long period is shown 100 rows at a time; the hours above cover the whole period
        var pager = com.asmsi.admin_system.service.Pager.of(request, page, rows.size(), 100);
        model.addAttribute("pager", pager);
        model.addAttribute("rows", pager.slice(rows));
        model.addAttribute("pendingHours", pendingHours);
        model.addAttribute("approvedHours", approvedHours);
        List<Employee> active = new ArrayList<>();
        for (Employee e : payroll.sorted(employees.findAll())) if (e.isActive()) active.add(e);
        model.addAttribute("employees", active);
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("canApprove", approvesOt());
        model.addAttribute("approverNames", flows.names(com.asmsi.admin_system.service.FlowService.Step.OT_APPROVE));
        model.addAttribute("settings", payroll.settings());
        model.addAttribute("activePage", "ot-approvals");
        return "hr-ot";
    }

    /** HR encodes an employee's OT form. */
    @PostMapping("/OtApprovals/file")
    public String fileOt(@RequestParam(required = false) Long employeeId, @RequestParam(required = false) String workDate,
                         @RequestParam(required = false) BigDecimal hours, @RequestParam(required = false) BigDecimal nightHours, @RequestParam(required = false) String timeIn,
                         @RequestParam(required = false) String timeOut, @RequestParam(required = false) String reason,
                         @RequestParam(defaultValue = "false") boolean special, RedirectAttributes redirect) {
        try {
            OtRequest r = attendance.fileOt(employeeId, parseDate(workDate), hours, nightHours, time(timeIn), time(timeOut), reason, special, "FORM", currentUser());
            notices.otFiled(r, me());
            redirect.addFlashAttribute("success", "Overtime encoded. It goes on the time sheet once it's approved.");
            return "redirect:/HR/OtApprovals?period=" + r.getPeriodId();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
            return "redirect:/HR/OtApprovals";
        }
    }

    static java.time.LocalTime time(String v) {
        try { return blank(v) ? null : java.time.LocalTime.parse(v.trim()); } catch (RuntimeException e) { return null; }
    }

    @PostMapping("/OtApprovals/{periodId}")
    public String decideOt(@PathVariable Long periodId, @RequestParam(required = false) List<Long> ids,
                           @RequestParam(defaultValue = "approve") String action,
                           @RequestParam Map<String, String> form, RedirectAttributes redirect) {
        PayrollPeriod p = periods.findById(periodId).orElse(null);
        if (p == null) return "redirect:/HR/OtApprovals";
        if (ids == null || ids.isEmpty()) {
            redirect.addFlashAttribute("error", "Tick the OT to approve or reject.");
        } else {
            try {
                boolean approve = !"reject".equals(action);
                Map<Long, BigDecimal> hours = new HashMap<>();
                for (Long id : ids) {
                    String v = form.get("h_" + id);
                    if (blank(v)) continue;
                    try { hours.put(id, new BigDecimal(v.trim())); } catch (NumberFormatException ex) { throw new IllegalArgumentException("Type the hours as a number, e.g. 2.5."); }
                }
                int n = attendance.decideOt(p, ids, approve, currentUser(), isAdmin(), hours);
                String done = approve ? "APPROVED" : "REJECTED";
                String emailed = notices.otDecided(otRequests.findAllById(ids).stream().filter(r -> done.equals(r.getStatus())).toList(), approve, me());
                redirect.addFlashAttribute("success", n + " OT " + (n == 1 ? "entry" : "entries") + (approve ? " approved and added to the time sheet." : " rejected.") + emailed);
            } catch (IllegalArgumentException | IllegalStateException ex) {
                redirect.addFlashAttribute("error", ex.getMessage());
            }
        }
        return "redirect:/HR/OtApprovals?period=" + periodId;
    }
}
