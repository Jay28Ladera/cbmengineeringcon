package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.payroll.*;
import com.asmsi.admin_system.repository.*;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.asmsi.admin_system.controller.HrEmployeeController.*;

/**
 * My HR: each signed-in employee's own payslips (locked payrolls only), leave and overtime. The account is
 * matched to the employee record through the organizational chart, and nothing here takes an employee id
 * from the request, so nobody can open another person's records.
 */
@Controller
@RequestMapping("/MyHR")
public class MyHrController {

    public record Slip(PayrollPeriod period, BigDecimal gross, BigDecimal deductions, BigDecimal net) {}
    public record LeaveRow(LeaveRequest leave, String kindLabel, boolean certificateNeeded, boolean certificateAttached) {}

    private final EmployeeRepository employees;
    private final OrganizationNodeRepository nodes;
    private final PayrollPeriodRepository periods;
    private final PayrollResultRepository results;
    private final PayrollService payroll;
    private final LeaveService leave;
    private final LeaveRequestRepository leaveRequests;
    private final OtRequestRepository otRequests;
    private final AttendanceService attendance;

    public MyHrController(EmployeeRepository employees, OrganizationNodeRepository nodes, PayrollPeriodRepository periods,
                          PayrollResultRepository results, PayrollService payroll, LeaveService leave,
                          LeaveRequestRepository leaveRequests, OtRequestRepository otRequests, AttendanceService attendance) {
        this.employees = employees; this.nodes = nodes; this.periods = periods; this.results = results; this.payroll = payroll;
        this.leave = leave; this.leaveRequests = leaveRequests; this.otRequests = otRequests; this.attendance = attendance;
    }

    private Employee mine(User me) {
        if (me == null) return null;
        for (OrganizationNode n : nodes.findByAccountUserId(me.getId())) {
            Employee e = employees.findByOrgNodeId(n.getId()).orElse(null);
            if (e != null) return e;
        }
        return null;
    }

    private PayLine myLine(PayrollPeriod p, Employee e) {
        if (!p.isLocked() || results.findByPeriodId(p.getId()).isEmpty()) return null;
        for (PayLine l : payroll.lines(p)) if (e.getId().equals(l.employeeId) && l.hasActivity()) return l;
        return null;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public String page(@AuthenticationPrincipal User me, @RequestParam(required = false) String pin, HttpSession session, Model model) {
        Employee e = mine(me);
        model.addAttribute("activePage", "my-hr");
        model.addAttribute("employee", e);
        if (e == null) return "my-hr";
        int year = LocalDate.now().getYear();
        long paySeconds = pins.secondsLeft(me, session);
        boolean show = paySeconds > 0; // the amounts are not put in the page otherwise
        if (pin == null) pins.forgetNext(session);
        model.addAttribute("paySeconds", paySeconds);
        model.addAttribute("askPin", pin != null);
        model.addAttribute("hasPin", pins.hasPin(me.getId()));
        List<Slip> slips = new ArrayList<>();
        int looked = 0;
        for (PayrollPeriod p : periods.findAllByOrderByStartDateDesc()) {
            if (!p.isLocked()) continue;
            if (++looked > 24) break; // about a year of cut-offs
            PayLine l = myLine(p, e);
            if (l != null) slips.add(show ? new Slip(p, l.grossPay, l.totalDeductions, l.netPay) : new Slip(p, null, null, null));
        }
        List<LeaveRow> leaves = new ArrayList<>();
        List<LeaveRequest> filed = leaveRequests.findTop50ByEmployeeIdOrderByStartDateDesc(e.getId());
        Map<Long, Long> certificates = files.counts("LEAVE", filed.stream().map(LeaveRequest::getId).toList());
        for (LeaveRequest l : filed) leaves.add(new LeaveRow(l, LeaveService.label(l.getKind()),
                l.isPaid() && LeaveService.needsCertificate(l.getKind()), certificates.containsKey(l.getId())));
        model.addAttribute("filingRules", LeaveService.filingRules());
        model.addAttribute("filingJson", leave.filingJson(e));
        List<LeaveService.Balance> balances = new ArrayList<>();
        for (LeaveKind k : LeaveService.allKinds()) if (k.usesCredits) {
            LeaveService.Balance b = leave.balance(e.getId(), year, k.code);
            if (b.credits().signum() > 0 || b.used().signum() > 0) balances.add(b);
        }
        List<Paper> papers = papers(e);
        model.addAttribute("papers", papers);
        model.addAttribute("toSign", papers.stream().filter(p -> !p.signed()).count());
        model.addAttribute("year", year);
        model.addAttribute("slips", slips);
        model.addAttribute("leaves", leaves);
        model.addAttribute("balances", balances);
        model.addAttribute("kinds", LeaveService.activeKinds());
        model.addAttribute("ot", otRequests.findTop30ByEmployeeIdOrderByWorkDateDesc(e.getId()));
        model.addAttribute("today", LocalDate.now().toString());
        return "my-hr";
    }

    @GetMapping("/payslip/{periodId}")
    @Transactional(readOnly = true)
    public String payslip(@PathVariable Long periodId, @AuthenticationPrincipal User me, HttpSession session, Model model) {
        Employee e = mine(me);
        PayrollPeriod p = periods.findById(periodId).orElse(null);
        PayLine l = e == null || p == null ? null : myLine(p, e);
        if (l == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!pins.isOpen(me, session)) return pins.ask("/MyHR/payslip/" + periodId, session);
        model.addAttribute("paySeconds", pins.secondsLeft(me, session));
        model.addAttribute("period", p);
        model.addAttribute("pages", List.of(List.of(l)));
        model.addAttribute("settings", payroll.settings());
        return "hr-payslips";
    }

    @PostMapping("/leave")
    public String fileLeave(@AuthenticationPrincipal User me, @RequestParam(required = false) String kind, @RequestParam(required = false) String startDate,
                            @RequestParam(required = false) String endDate, @RequestParam(defaultValue = "false") boolean halfDay,
                            @RequestParam(required = false) String reason, RedirectAttributes ra) {
        return act(me, ra, e -> {
            notices.leaveFiled(leave.file(e.getId(), kind, parseDate(startDate), parseDate(endDate), halfDay, reason, me.getName()), me);
            return "Leave filed. You'll see here when it's approved.";
        });
    }

    /** The employee's own medical certificate, for a leave still waiting for approval. */
    @PostMapping("/leave/{id}/certificate")
    public String certificate(@PathVariable Long id, @AuthenticationPrincipal User me,
                              @RequestParam(name = "files", required = false) List<org.springframework.web.multipart.MultipartFile> uploads, RedirectAttributes ra) {
        return act(me, ra, e -> {
            LeaveRequest l = leaveRequests.findById(id).orElse(null);
            if (l == null || !e.getId().equals(l.getEmployeeId())) throw new IllegalArgumentException("That leave isn't yours.");
            if (!l.isPending()) throw new IllegalArgumentException("This leave is already decided. Give the certificate to HR.");
            files.check(uploads, true, "Choose a file to attach.");
            try { files.addOwn(com.asmsi.admin_system.service.AttachmentService.Owner.LEAVE, id, uploads, "Medical certificate", me); }
            catch (java.io.IOException ex) { throw new IllegalStateException("The file couldn't be read. Try again."); }
            return "Certificate attached.";
        });
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.AttachmentService files;

    @PostMapping("/leave/{id}/cancel")
    public String cancelLeave(@PathVariable Long id, @AuthenticationPrincipal User me, RedirectAttributes ra) {
        return act(me, ra, e -> {
            LeaveRequest l = leaveRequests.findById(id).orElse(null);
            if (l == null || !e.getId().equals(l.getEmployeeId())) throw new IllegalArgumentException("That leave isn't yours.");
            if (!l.isPending()) throw new IllegalArgumentException("Only a leave still waiting for approval can be cancelled here. Ask HR.");
            leave.cancel(l, me.getName(), false);
            return "Leave cancelled.";
        });
    }

    @PostMapping("/overtime")
    public String fileOt(@AuthenticationPrincipal User me, @RequestParam(required = false) String workDate, @RequestParam(required = false) BigDecimal hours, @RequestParam(required = false) BigDecimal nightHours,
                         @RequestParam(required = false) String timeIn, @RequestParam(required = false) String timeOut,
                         @RequestParam(required = false) String reason, RedirectAttributes ra) {
        return act(me, ra, e -> {
            notices.otFiled(attendance.fileOt(e.getId(), parseDate(workDate), hours, nightHours, HrLeaveController.time(timeIn), HrLeaveController.time(timeOut), reason, false, "SELF", me.getName()), me);
            return "Overtime filed. It's paid once it's approved.";
        });
    }

    /** A memo or contract of this employee, on the page where it is read and signed. */
    public record Paper(String kind, String title, java.time.LocalDateTime on, boolean signed, LocalDate replyBy, String link) {}
    @org.springframework.beans.factory.annotation.Autowired private HrMemoRepository memos;
    @org.springframework.beans.factory.annotation.Autowired private HrMemoCopyRepository copies;
    @org.springframework.beans.factory.annotation.Autowired private HrContractRepository contracts;

    private List<Paper> papers(Employee e) {
        List<Paper> out = new ArrayList<>();
        for (HrMemoCopy c : copies.findByEmployeeIdOrderByIdDesc(e.getId())) memos.findById(c.memoId).filter(HrMemo::isIssued)
                .ifPresent(m -> out.add(new Paper(m.getKindLabel(), m.subject, m.issuedAt, c.isSigned() || c.isRefused(), c.reply == null ? m.replyBy : null, "/m/" + c.publicToken)));
        for (HrContract c : contracts.findByEmployeeIdOrderByIdDesc(e.getId())) if ((c.isSent() || c.isSigned()) && c.publicToken != null)
            out.add(new Paper("Contract", c.title, c.cbmSignedAt, c.isSigned(), null, "/c/" + c.publicToken));
        out.sort(Comparator.comparing(Paper::signed).thenComparing(Paper::on, Comparator.reverseOrder()));
        return out;
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.HrNotices notices;

    // ---- the PIN in front of the amounts

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.PayPinService pins;

    @PostMapping("/pin/{what}")
    public String pin(@PathVariable String what, @AuthenticationPrincipal User me, @RequestParam(required = false) String pin, @RequestParam(required = false) String again,
                      @RequestParam(required = false) String current, @RequestParam(required = false) String password, @RequestParam(required = false) String code,
                      HttpSession session, RedirectAttributes ra) {
        if (mine(me) == null) return "redirect:/MyHR";
        try {
            switch (what) {
                case "enter" -> pins.enter(me, pin, session);
                case "create" -> { pins.create(me, password, pin, again, session); ra.addFlashAttribute("success", "Your PIN is set."); }
                case "change" -> { pins.change(me, current, pin, again, session); ra.addFlashAttribute("success", "Your PIN was changed."); }
                case "code" -> { pins.sendCode(me, session); ra.addFlashAttribute("pinForm", "renew"); return "redirect:/MyHR?pin=1"; }
                case "renew" -> { pins.renew(me, code, password, pin, again, session); ra.addFlashAttribute("success", "Your new PIN is set."); }
                case "hide" -> { pins.hide(session); return "redirect:/MyHR"; }
                default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            return "redirect:" + pins.takeNext(session);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("pinError", e.getMessage());
            ra.addFlashAttribute("pinForm", what.equals("change") || what.equals("renew") ? what : "enter");
            return "redirect:/MyHR?pin=1";
        }
    }

    private interface Action { String run(Employee e); }

    private String act(User me, RedirectAttributes ra, Action a) {
        Employee e = mine(me);
        if (e == null) return "redirect:/MyHR";
        try { ra.addFlashAttribute("success", a.run(e)); }
        catch (IllegalArgumentException | IllegalStateException ex) { ra.addFlashAttribute("error", ex.getMessage()); }
        return "redirect:/MyHR";
    }
}
