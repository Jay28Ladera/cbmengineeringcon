package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.payroll.PayrollService;
import com.asmsi.admin_system.repository.*;
import com.asmsi.admin_system.service.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.*;

/** HR › Memos and warnings: memorandums, notices to explain and written warnings, and who received them. */
@Controller
@RequestMapping("/HR/Memos")
public class HrMemoController {

    /** One line of the list. */
    public record Row(HrMemo m, long copies, long signed, long replies, String to) {}

    private final HrMemoRepository memos;
    private final HrMemoCopyRepository copies;
    private final EmployeeRepository employees;
    private final PayrollService payroll;
    private final HrPaperService paper;
    private final AttachmentService files;
    private final AuthUtil auth;

    public HrMemoController(HrMemoRepository memos, HrMemoCopyRepository copies, EmployeeRepository employees, PayrollService payroll, HrPaperService paper, AttachmentService files, AuthUtil auth) {
        this.memos = memos; this.copies = copies; this.employees = employees; this.payroll = payroll; this.paper = paper; this.files = files; this.auth = auth;
    }

    private HrMemo find(Long id) { return memos.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); }

    @GetMapping
    @Transactional(readOnly = true)
    public String list(@RequestParam(defaultValue = "all") String show, @RequestParam(required = false) Long employee, Model model) {
        Map<Long, Object[]> n = new HashMap<>();
        for (Object[] r : copies.countByMemo()) n.put((Long) r[0], r);
        Set<Long> only = employee == null ? null : new HashSet<>(copies.findByEmployeeIdOrderByIdDesc(employee).stream().map(c -> c.memoId).toList());
        List<Row> rows = memos.findAllByOrderByIdDesc().stream()
                .filter(m -> only == null || only.contains(m.id))
                .filter(m -> switch (show) { case "memos" -> m.isGeneral(); case "warnings" -> !m.isGeneral(); default -> true; })
                .limit(500)
                .map(m -> { Object[] r = n.getOrDefault(m.id, new Object[]{m.id, 0L, 0L, 0L, ""}); long c = (Long) r[1];
                    return new Row(m, c, (Long) r[2], (Long) r[3], m.audience != null ? m.audience : c == 1 ? (String) r[4] : c + " people"); }).toList();
        model.addAttribute("rows", rows);
        model.addAttribute("show", show);
        model.addAttribute("person", employee == null ? null : employees.findById(employee).orElse(null));
        model.addAttribute("activePage", "memos");
        return "hr-memos";
    }

    @GetMapping("/new")
    @Transactional
    public String form(@RequestParam(required = false) String kind, @RequestParam(required = false) Long employee, Model model) {
        if (!model.containsAttribute("m")) {
            HrMemo m = new HrMemo();
            if (kind != null && HrMemo.KINDS.containsKey(kind)) m.kind = kind;
            model.addAttribute("m", m);
            model.addAttribute("picked", employee == null ? Set.of() : Set.of(employee));
            model.addAttribute("audience", employee != null || !m.isGeneral() ? "PEOPLE" : "ALL");
        }
        return formPage(model);
    }

    @GetMapping("/{id}/edit")
    @Transactional
    public String edit(@PathVariable Long id, Model model) {
        HrMemo m = find(id);
        if (!m.isDraft()) return "redirect:/HR/Memos/" + id;
        if (!model.containsAttribute("m")) {
            model.addAttribute("m", m);
            model.addAttribute("picked", new HashSet<>(copies.findByMemoIdOrderByEmployeeNameAsc(id).stream().map(c -> c.employeeId).toList()));
            model.addAttribute("audience", m.audience == null ? "PEOPLE" : m.audience.equals("All employees") ? "ALL" : "DEPT");
        }
        return formPage(model);
    }

    private String formPage(Model model) {
        payroll.syncFromOrgChart(); // someone just added to the org chart can be picked
        List<Employee> all = active();
        model.addAttribute("people", all);
        model.addAttribute("departments", departments(all));
        model.addAttribute("kinds", HrMemo.KINDS);
        model.addAttribute("fiveDays", LocalDate.now().plusDays(5));
        model.addAttribute("activePage", "memos");
        return "hr-memo-form";
    }

    private List<Employee> active() { return employees.findByActiveTrue().stream().sorted(Comparator.comparing(e -> e.getFullName().toLowerCase(Locale.ROOT))).toList(); }
    private static Collection<String> departments(List<Employee> all) {
        Map<String, String> d = new TreeMap<>();
        for (Employee e : all) if (e.getDepartment() != null && !e.getDepartment().isBlank()) d.putIfAbsent(DepartmentAccess.keyOf(e.getDepartment()), e.getDepartment().trim());
        return d.values();
    }

    @PostMapping
    @Transactional
    public String save(@RequestParam(required = false) Long id, @RequestParam(defaultValue = "MEMO") String kind, @RequestParam(required = false) String subject, @RequestParam(required = false) String body,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate incidentDate, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate replyBy,
                       @RequestParam(defaultValue = "PEOPLE") String audience, @RequestParam(required = false) String department, @RequestParam(required = false) List<Long> people, RedirectAttributes ra) {
        HrMemo m = id == null ? new HrMemo() : find(id);
        if (!m.isDraft()) { ra.addFlashAttribute("error", "This memo was already issued."); return "redirect:/HR/Memos/" + id; }
        try {
            if (blank(subject)) throw new IllegalArgumentException("Enter the subject.");
            if (blank(body)) throw new IllegalArgumentException("Write the memo.");
            if (body.trim().length() > 10000) throw new IllegalArgumentException("The memo is too long. Keep it under 10,000 characters.");
            String k = HrMemo.KINDS.containsKey(kind) ? kind : "MEMO";
            boolean general = "MEMO".equals(k);
            if (!general && incidentDate != null && incidentDate.isAfter(LocalDate.now())) throw new IllegalArgumentException("The date it happened can't be after today.");
            if (!general && replyBy != null && replyBy.isBefore(LocalDate.now())) throw new IllegalArgumentException("The explanation can't be due before today.");
            if ("EXPLAIN".equals(k) && replyBy == null) throw new IllegalArgumentException("Enter when the explanation is due. The usual is at least 5 days.");
            List<Employee> all = active(), to; String who = null;
            if (general && "ALL".equals(audience)) { to = all; who = "All employees"; }
            else if (general && "DEPT".equals(audience)) { String key = DepartmentAccess.keyOf(department); to = key.isEmpty() ? List.of() : all.stream().filter(e -> DepartmentAccess.keyOf(e.getDepartment()).equals(key)).toList(); who = blank(department) ? null : department.trim() + " department"; }
            else { Set<Long> ids = people == null ? Set.of() : new HashSet<>(people); to = all.stream().filter(e -> ids.contains(e.getId())).toList(); }
            if (to.isEmpty()) throw new IllegalArgumentException("Choose who the memo is for.");
            m.kind = k; m.subject = cut(subject, 200); m.body = body.trim(); m.audience = who;
            m.incidentDate = general ? null : incidentDate; m.replyBy = general ? null : replyBy;
            paper.saveMemo(m, to, auth.getCurrentUser());
            ra.addFlashAttribute("success", "Draft saved. Check it, then issue it.");
            return "redirect:/HR/Memos/" + m.id;
        } catch (IllegalArgumentException e) {
            HrMemo d = new HrMemo(); // what was typed, not the record
            d.id = id; d.kind = kind; d.subject = subject; d.body = body; d.incidentDate = incidentDate; d.replyBy = replyBy; d.audience = department;
            ra.addFlashAttribute("m", d); ra.addFlashAttribute("audience", audience); ra.addFlashAttribute("typedDepartment", department); ra.addFlashAttribute("picked", people == null ? Set.of() : new HashSet<>(people));
            ra.addFlashAttribute("error", e.getMessage());
            return id == null ? "redirect:/HR/Memos/new" : "redirect:/HR/Memos/" + id + "/edit";
        }
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public String view(@PathVariable Long id, Model model) {
        HrMemo m = find(id);
        List<HrMemoCopy> all = copies.findByMemoIdOrderByEmployeeNameAsc(id);
        model.addAttribute("m", m);
        model.addAttribute("copies", all);
        model.addAttribute("copy", all.size() == 1 ? all.get(0) : null);
        model.addAttribute("signedCount", all.stream().filter(HrMemoCopy::isSigned).count());
        // earlier notices and warnings, when it is for one person
        List<HrMemo> before = new ArrayList<>();
        if (!m.isGeneral() && all.size() == 1) for (HrMemoCopy c : copies.findByEmployeeIdOrderByIdDesc(all.get(0).employeeId))
            if (!c.memoId.equals(id)) memos.findById(c.memoId).filter(x -> !x.isGeneral() && x.isIssued()).ifPresent(before::add);
        model.addAttribute("before", before);
        model.addAttribute("activePage", "memos");
        return "hr-memo";
    }

    @PostMapping("/{id}/issue")
    public String issue(@PathVariable Long id, RedirectAttributes ra) { return act(id, ra, () -> "Issued." + paper.issue(find(id), auth.getCurrentUser())); }

    @PostMapping("/{id}/cancel")
    public String cancel(@PathVariable Long id, @RequestParam(required = false) String reason, RedirectAttributes ra) { return act(id, ra, () -> { paper.cancel(find(id), reason, auth.getCurrentUser()); return "Memo cancelled. It stays on record."; }); }

    @PostMapping("/{id}/copy/{copy}/{what}")
    public String copy(@PathVariable Long id, @PathVariable Long copy, @PathVariable String what, @RequestParam(required = false) String note, RedirectAttributes ra) {
        HrMemoCopy c = copies.findById(copy).filter(x -> x.memoId.equals(id)).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!what.equals("paper") && !what.equals("refused")) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return act(id, ra, () -> { paper.paper(c, what.equals("refused"), note, auth.getCurrentUser()); return what.equals("paper") ? "Recorded as signed on paper. Attach the signed copy under Files." : "Recorded that " + c.employeeName + " would not sign."; });
    }

    @PostMapping("/{id}/delete")
    @Transactional
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        HrMemo m = find(id);
        if (!m.isDraft()) { ra.addFlashAttribute("error", "An issued memo stays on record. Cancel it instead."); return "redirect:/HR/Memos/" + id; }
        copies.deleteAll(copies.findByMemoIdOrderByEmployeeNameAsc(id));
        files.removeAll(AttachmentService.Owner.MEMO, id);
        memos.delete(m);
        ra.addFlashAttribute("success", "Draft deleted.");
        return "redirect:/HR/Memos";
    }

    private interface Step { String run(); }
    private String act(Long id, RedirectAttributes ra, Step s) {
        try { ra.addFlashAttribute("success", s.run()); } catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/HR/Memos/" + id;
    }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String cut(String s, int n) { String t = s.trim(); return t.length() <= n ? t : t.substring(0, n); }
}
