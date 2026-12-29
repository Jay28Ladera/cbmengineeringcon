package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.DeductionPlan;
import com.asmsi.admin_system.entity.Employee;
import com.asmsi.admin_system.entity.LeaveRequest;
import com.asmsi.admin_system.entity.OtRequest;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.payroll.LeaveService;
import com.asmsi.admin_system.repository.EmployeeRepository;
import com.asmsi.admin_system.service.AttachmentService;
import com.asmsi.admin_system.service.HrNotices;
import com.asmsi.admin_system.service.NoticeService;
import com.asmsi.admin_system.service.PublicFormGuard;
import com.asmsi.admin_system.website.*;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.*;

/**
 * Forms anyone can open without signing in: a job application from the website, and the requests of an employee, who only
 * types their company ID: leave, overtime, a cash advance or a loan. The ID shows the name, position and leave days left, never pay or loans.
 * Nothing takes effect until it is approved, and the employee gets an email about every request made with their ID.
 */
@Controller
public class PublicFormsController {
    private static final Logger log = LoggerFactory.getLogger(PublicFormsController.class);
    private static final Set<String> FILES = Set.of("pdf", "doc", "docx", "jpg", "jpeg", "png", "webp", "heic");

    private final JobOpeningRepository jobs;
    private final JobApplicationRepository applications;
    private final EmployeeRepository employees;
    private final LeaveService leave;
    private final HrNotices hrNotices;
    private final NoticeService notices;
    private final AttachmentService files;
    private final PublicFormGuard guard;

    public PublicFormsController(JobOpeningRepository jobs, JobApplicationRepository applications, EmployeeRepository employees, LeaveService leave,
                                 HrNotices hrNotices, NoticeService notices, AttachmentService files, PublicFormGuard guard) {
        this.jobs = jobs; this.applications = applications; this.employees = employees; this.leave = leave;
        this.hrNotices = hrNotices; this.notices = notices; this.files = files; this.guard = guard;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String cut(String s, int n) { if (blank(s)) return null; s = s.trim(); return s.length() > n ? s.substring(0, n) : s; }
    private static LocalDate date(String s) { try { return blank(s) ? null : LocalDate.parse(s.trim()); } catch (Exception e) { return null; } }
    /** Who a file came from, for people without an account. */
    private static User outsider(String name) { User u = new User(); u.setName(name); return u; }

    // ================================================================== job application

    @GetMapping("/apply")
    public String applyForm(@RequestParam(required = false) Long job, Model model) {
        List<JobOpening> open = jobs.findAllByOrderBySortOrderAscIdAsc().stream().filter(JobOpening::isShown).toList();
        model.addAttribute("jobs", open);
        if (!model.containsAttribute("jobId")) model.addAttribute("jobId", job);
        return "apply";
    }

    @PostMapping("/apply")
    public String apply(@RequestParam(required = false) String fullName, @RequestParam(required = false) String address, @RequestParam(required = false) String phone,
                        @RequestParam(required = false) String email, @RequestParam(required = false) Long jobId, @RequestParam(required = false) String otherPosition,
                        @RequestParam(required = false) String message, @RequestParam(required = false) MultipartFile resume,
                        @RequestParam(required = false) MultipartFile coverLetter, @RequestParam(required = false) MultipartFile picture,
                        @RequestParam(required = false) String website, HttpServletRequest request, RedirectAttributes ra) {
        if (!blank(website)) return "redirect:/apply?sent"; // a hidden field only bots fill in
        try {
            if (blank(fullName) || blank(address) || blank(phone)) throw new IllegalArgumentException("Enter your name, address and contact number.");
            if (phone.replaceAll("\\D", "").length() < 7) throw new IllegalArgumentException("Check your contact number.");
            JobOpening j = jobId == null ? null : jobs.findById(jobId).filter(JobOpening::isShown).orElse(null);
            String position = j != null ? j.title : cut(otherPosition, 160);
            if (position == null) throw new IllegalArgumentException("Choose the job, or type the kind of work you do.");
            check(resume, "résumé"); check(coverLetter, "cover letter"); check(picture, "picture");
            if (resume == null || resume.isEmpty()) throw new IllegalArgumentException("Attach your résumé.");
            if (!guard.allow("apply|" + request.getRemoteAddr(), 5, 60)) throw new IllegalArgumentException("Too many applications were sent from this connection. Please try again in an hour.");
            JobApplication a = new JobApplication();
            a.fullName = cut(fullName, 160); a.address = cut(address, 300); a.phone = cut(phone, 40); a.email = cut(email, 160);
            a.jobId = j == null ? null : j.id; a.position = position; a.message = cut(message, 1500);
            applications.save(a);
            attach(a, resume, "Resume"); attach(a, coverLetter, "Cover letter"); attach(a, picture, "Picture");
            notices.toModule(AccessModule.HR, null, "applicant", "New applicant: " + a.position, a.fullName + " · " + a.phone, "/HR/Applicants/" + a.id);
            return "redirect:/apply?sent";
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            keep(ra, "fullName", fullName, "address", address, "phone", phone, "email", email, "otherPosition", otherPosition, "message", message);
            ra.addFlashAttribute("jobId", jobId);
            return "redirect:/apply";
        }
    }

    private static void keep(RedirectAttributes ra, String... kv) { for (int i = 0; i < kv.length; i += 2) if (kv[i + 1] != null) ra.addFlashAttribute(kv[i], cut(kv[i + 1], 1500)); }

    private static void check(MultipartFile f, String what) {
        if (f == null || f.isEmpty()) return;
        String n = f.getOriginalFilename() == null ? "" : f.getOriginalFilename().toLowerCase(Locale.ROOT);
        if (!FILES.contains(n.substring(n.lastIndexOf('.') + 1))) throw new IllegalArgumentException("Send your " + what + " as a PDF, Word file or picture.");
        if (f.getSize() > 5 * 1024 * 1024) throw new IllegalArgumentException("Your " + what + " is larger than 5 MB. Please send a smaller file.");
    }

    private void attach(JobApplication a, MultipartFile f, String category) {
        if (f == null || f.isEmpty()) return;
        try { files.addOwn(AttachmentService.Owner.APPLICANT, a.id, List.of(f), category, outsider(a.fullName)); }
        catch (Exception e) { log.warn("Application {}: {} not saved: {}", a.id, category, e.toString()); a.notes = cut((a.notes == null ? "" : a.notes + " ") + category + " could not be saved. Ask the applicant to send it again.", 1500); applications.save(a); }
    }

    // ================================================================== employee requests without signing in

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.DeductionPlanRepository plans;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.payroll.PayrollService payroll;

    /** The form's first address, kept for links already shared or emailed. */
    @GetMapping("/leave-form")
    public String oldAddress(@RequestParam java.util.Map<String, String> params, org.springframework.web.servlet.mvc.support.RedirectAttributes redirect) {
        params.forEach(redirect::addAttribute);
        return "redirect:/employee-requests";
    }

    @GetMapping("/employee-requests")
    public String leaveForm(Model model) {
        model.addAttribute("kinds", LeaveService.activeKinds());
        return "employee-requests";
    }

    /** Name, position and leave days left of the employee with this company ID. */
    @GetMapping("/employee-requests/lookup")
    @ResponseBody
    public org.springframework.http.ResponseEntity<Map<String, Object>> lookup(@RequestParam(required = false) String no, HttpServletRequest request) {
        Map<String, Object> out;
        try {
            if (!guard.allow("find|" + request.getRemoteAddr(), 40, 15)) throw new IllegalArgumentException("Too many tries. Please wait 15 minutes, or ask HR.");
            Employee e = byNumber(no);
            out = leave.filingInfo(e);
            out.put("name", e.getFullName()); out.put("position", nz(e.getPosition())); out.put("department", nz(e.getDepartment()));
        } catch (IllegalArgumentException x) { out = Map.of("error", x.getMessage()); }
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(out);
    }

    private static String nz(String s) { return s == null ? "" : s; }
    private static String code(String s) { return nz(s).toUpperCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", ""); }

    /** The active employee with this company ID; capitals, spaces and dashes don't matter. */
    private Employee byNumber(String no) {
        String c = code(no);
        if (c.isEmpty()) throw new IllegalArgumentException("Type your employee ID.");
        List<Employee> match = withCode(c);
        if (match.isEmpty()) { payroll.syncFromOrgChart(); match = withCode(c); } // just added on the org chart
        if (match.isEmpty()) throw new IllegalArgumentException("No employee has this ID. Check your company ID, or ask HR to put it on your record.");
        if (match.size() > 1) throw new IllegalArgumentException("More than one employee has this ID. Please ask HR to correct it.");
        return match.get(0);
    }
    private List<Employee> withCode(String c) { return employees.findByActiveTrue().stream().filter(e -> code(e.getEmployeeNo()).equals(c)).toList(); }

    @PostMapping("/employee-requests")
    public String request(@RequestParam(required = false) String employeeNo, @RequestParam(defaultValue = "LEAVE") String type, @RequestParam(required = false) String kind,
                          @RequestParam(required = false) String startDate, @RequestParam(required = false) String endDate, @RequestParam(defaultValue = "false") boolean halfDay,
                          @RequestParam(required = false) String amount, @RequestParam(required = false) String cutoffs, @RequestParam(required = false) String email,
                          @RequestParam(required = false) String workDate, @RequestParam(required = false) String hours, @RequestParam(required = false) String nightHours,
                          @RequestParam(required = false) String timeIn, @RequestParam(required = false) String timeOut,
                          @RequestParam(required = false) String reason, @RequestParam(required = false) MultipartFile certificate,
                          @RequestParam(required = false) String website, HttpServletRequest request, RedirectAttributes ra) {
        if (!blank(website)) return "redirect:/employee-requests?sent";
        try {
            boolean ot = "OVERTIME".equals(type); // one request per day worked, often several at the end of a cut-off
            if (!guard.allow((ot ? "ot|" : "leave|") + request.getRemoteAddr(), ot ? 60 : 20, 15) || !guard.allow((ot ? "ot-no|" : "leave-no|") + code(employeeNo), ot ? 20 : 6, 15))
                throw new IllegalArgumentException("Too many tries. Please wait 15 minutes, or ask HR to file it.");
            Employee e = byNumber(employeeNo);
            if (blank(reason)) throw new IllegalArgumentException("Enter the reason.");
            String to = cut(email, 160);
            if (to != null && !to.matches("[^@\\s,;<>]+@[^@\\s,;<>]+\\.[^@\\s,;<>]+")) throw new IllegalArgumentException("Check your email address.");
            String by = cut(e.getFullName(), 100) + " (request form)";
            if ("LOAN".equals(type) || "CASH_ADVANCE".equals(type)) {
                DeductionPlan d = money(e, type, amount, cutoffs, reason, to, by);
                hrNotices.loanStep(d, com.asmsi.admin_system.service.FlowService.Step.LOAN_PM, null);
                hrNotices.received(d);
                ra.addFlashAttribute("reference", ("LOAN".equals(type) ? "LN-" : "CA-") + d.getId());
            } else if ("OVERTIME".equals(type)) {
                OtRequest r = overtime(e, date(workDate), hours, nightHours, timeIn, timeOut, reason, to, by);
                hrNotices.otFiled(r, null);
                hrNotices.received(r);
                ra.addFlashAttribute("reference", "OT-" + r.getId());
            } else {
                check(certificate, "certificate");
                LeaveRequest l = leave.file(e.getId(), kind, date(startDate), date(endDate), halfDay, reason, by);
                if (to != null) { l.contactEmail = to; l = leaveRequests.save(l); }
                if (certificate != null && !certificate.isEmpty()) {
                    try { files.addOwn(AttachmentService.Owner.LEAVE, l.getId(), List.of(certificate), "Medical certificate", outsider(e.getFullName())); }
                    catch (Exception x) { log.warn("Leave {}: certificate not saved: {}", l.getId(), x.toString()); ra.addFlashAttribute("error", "Your certificate could not be saved. Please give it to HR."); }
                }
                hrNotices.leaveFiled(l, null);
                hrNotices.received(l);
                ra.addFlashAttribute("reference", "L-" + l.getId());
            }
            ra.addFlashAttribute("answerByEmail", to != null);
            return "redirect:/employee-requests?sent";
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            keep(ra, "employeeNo", employeeNo, "type", type, "kind", kind, "startDate", startDate, "endDate", endDate, "reason", reason, "amount", amount, "cutoffs", cutoffs, "email", email,
                    "workDate", workDate, "hours", hours, "nightHours", nightHours, "timeIn", timeIn, "timeOut", timeOut);
            return "redirect:/employee-requests";
        }
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.LeaveRequestRepository leaveRequests;

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.OtRequestRepository otRequests;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.payroll.AttendanceService attendance;

    /** Overtime to approve: PM, OM or HR. What HR encoded or the employee already sent for that day can't be replaced from here. */
    private OtRequest overtime(Employee e, LocalDate day, String hours, String nightHours, String timeIn, String timeOut, String reason, String email, String by) {
        if (day == null) throw new IllegalArgumentException("Enter the date of the overtime.");
        java.math.BigDecimal h, night;
        try { night = blank(nightHours) ? null : new java.math.BigDecimal(nightHours.trim()); h = blank(hours) && night != null ? null : new java.math.BigDecimal(nz(hours).trim()); }
        catch (NumberFormatException x) { throw new IllegalArgumentException("Enter the overtime hours, for example 2.5, or the night hours."); }
        if (otRequests.findTop30ByEmployeeIdOrderByWorkDateDesc(e.getId()).stream().anyMatch(o -> day.equals(o.getWorkDate()) && (o.isSpecial() || o.isPending() && !o.isFromLogs())))
            throw new IllegalArgumentException("There is already an overtime request for that day. Please ask HR to change it.");
        OtRequest r = attendance.fileOt(e.getId(), day, h, night, HrLeaveController.time(timeIn), HrLeaveController.time(timeOut), reason, false, "SELF", cut(by, 120));
        r.contactEmail = email;
        return otRequests.save(r);
    }

    /** A loan or cash advance to approve: PM, OM, CEO, then HR releases it. HR sets the first deduction when releasing. */
    private DeductionPlan money(Employee e, String type, String amount, String cutoffs, String reason, String email, String by) {
        java.math.BigDecimal total;
        try { total = new java.math.BigDecimal(nz(amount).replace(",", "").trim()).setScale(2, java.math.RoundingMode.HALF_UP); }
        catch (NumberFormatException x) { throw new IllegalArgumentException("Enter the amount."); }
        if (total.compareTo(java.math.BigDecimal.ONE) < 0 || total.compareTo(new java.math.BigDecimal("1000000")) > 0) throw new IllegalArgumentException("Check the amount.");
        int n = 1;
        if ("LOAN".equals(type)) {
            try { n = Integer.parseInt(nz(cutoffs).trim()); } catch (NumberFormatException x) { n = 0; }
            if (n < 1 || n > 48) throw new IllegalArgumentException((n > 48 ? "You typed " + n + " payments. " : "") + "Enter how many times you will pay, from 1 to 48 cut-offs. This is not the amount in pesos.");
        }
        String what = "LOAN".equals(type) ? "loan" : "cash advance";
        if (plans.findByEmployeeIdAndKind(e.getId(), type).stream().anyMatch(p -> p.isWaiting() || p.isApproved()))
            throw new IllegalArgumentException("You already have a " + what + " request that is not finished yet. Please ask HR about it.");
        DeductionPlan d = new DeductionPlan();
        d.setEmployeeId(e.getId()); d.setKind(type); d.setDescription(cut(reason, 200)); d.setTotalAmount(total); d.setBalance(total);
        d.setPerCutoff(total.divide(java.math.BigDecimal.valueOf(n), 2, java.math.RoundingMode.CEILING));
        d.setStartDate(LocalDate.now()); d.setActive(false); d.approvalStatus = "WAIT_PM"; d.requestedBy = cut(by, 120); d.contactEmail = email;
        return plans.save(d);
    }
}
