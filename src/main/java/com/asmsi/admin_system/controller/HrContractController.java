package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.accounting.SubconContract;
import com.asmsi.admin_system.accounting.SubconContractRepository;
import com.asmsi.admin_system.admin.SettingsService;
import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.inventory.*;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** HR › Contracts: employment contracts and subcontract agreements, written from templates and signed on the portal or on paper. */
@Controller
@RequestMapping("/HR/Contracts")
public class HrContractController {

    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);

    private final HrContractRepository contracts;
    private final HrContractTemplateRepository templates;
    private final ContractTexts texts;
    private final EmployeeRepository employees;
    private final PayrollService payroll;
    private final SupplierRepository suppliers;
    private final SubconContractRepository subcontracts;
    private final Lookups lookups;
    private final SettingsService settings;
    private final InventoryService numbers;
    private final HrPaperService paper;
    private final NoticeService notices;
    private final AttachmentService files;
    private final EmailService email;
    private final AuthUtil auth;

    public HrContractController(HrContractRepository contracts, HrContractTemplateRepository templates, ContractTexts texts, EmployeeRepository employees, PayrollService payroll, SupplierRepository suppliers,
                                SubconContractRepository subcontracts, Lookups lookups, SettingsService settings, InventoryService numbers, HrPaperService paper, NoticeService notices,
                                AttachmentService files, EmailService email, AuthUtil auth) {
        this.contracts = contracts; this.templates = templates; this.texts = texts; this.employees = employees; this.payroll = payroll; this.suppliers = suppliers; this.subcontracts = subcontracts; this.lookups = lookups;
        this.settings = settings; this.numbers = numbers; this.paper = paper; this.notices = notices; this.files = files; this.email = email; this.auth = auth;
    }

    /** HR prepares employee contracts without seeing the rate; administrators see it. */
    private boolean hidesRate(HrContract c) { return !c.isSubcontract() && !AccessService.isAdminRole(auth.getCurrentUser().getRole()); }

    private HrContract find(Long id) { return contracts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); }

    @GetMapping
    @Transactional(readOnly = true)
    public String list(@RequestParam(defaultValue = "all") String show, Model model) {
        List<HrContract> all = contracts.findAllByOrderByIdDesc();
        model.addAttribute("rows", all.stream().filter(c -> switch (show) {
            case "employees" -> !c.isSubcontract(); case "subcontractors" -> c.isSubcontract(); case "waiting" -> c.isSent(); case "ending" -> c.isEnding(); default -> true; }).limit(500).toList());
        model.addAttribute("waiting", all.stream().filter(HrContract::isSent).count());
        model.addAttribute("ending", all.stream().filter(HrContract::isEnding).count());
        model.addAttribute("show", show);
        model.addAttribute("activePage", "contracts");
        return "hr-contracts";
    }

    @GetMapping("/new")
    @Transactional
    public String form(@RequestParam(defaultValue = "EMPLOYEE") String party, @RequestParam(required = false) Long employee, @RequestParam(required = false) Long supplier, Model model) {
        boolean sub = "SUBCON".equals(party);
        if (!sub) payroll.syncFromOrgChart();
        model.addAttribute("sub", sub);
        model.addAttribute("texts", texts.all().stream().filter(t -> t.party().equals(sub ? "SUBCON" : "EMPLOYEE")).toList());
        model.addAttribute("people", employees.findByActiveTrue().stream().sorted(Comparator.comparing(e -> e.getFullName().toLowerCase(Locale.ROOT))).toList());
        model.addAttribute("subs", suppliers.findByActiveTrueOrderByNameAsc().stream().filter(Supplier::isSubcon).toList());
        model.addAttribute("jobs", lookups.openJobOrders());
        model.addAttribute("today", LocalDate.now());
        if (!model.containsAttribute("f")) { Map<String, String> f = new HashMap<>(); if (employee != null) f.put("employeeId", "" + employee); if (supplier != null) f.put("supplierId", "" + supplier); model.addAttribute("f", f); }
        model.addAttribute("activePage", "contracts");
        return "hr-contract-new";
    }

    @PostMapping("/new")
    @Transactional
    public String create(@RequestParam Map<String, String> f, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate, RedirectAttributes ra) {
        boolean sub = "SUBCON".equals(f.get("party"));
        try {
            User me = auth.getCurrentUser();
            ContractTexts.Text t = texts.find(f.get("template")).filter(x -> x.party().equals(sub ? "SUBCON" : "EMPLOYEE")).orElseThrow(() -> new IllegalArgumentException("Choose the kind of contract."));
            if (startDate != null && endDate != null && endDate.isBefore(startDate)) throw new IllegalArgumentException("The end date is before the start date.");
            if ("PROBATIONARY".equals(t.code()) && startDate != null && endDate != null && endDate.isAfter(startDate.plusMonths(6))) throw new IllegalArgumentException("A probationary period can't be longer than 6 months.");
            HrContract c = new HrContract();
            Map<String, String> v = new HashMap<>();
            c.party = sub ? "SUBCON" : "EMPLOYEE"; c.jobOrderId = number(f.get("jobOrderId"));
            Lookups.JobRef job = c.jobOrderId == null ? null : lookups.jobMap().get(c.jobOrderId);
            if (job != null) v.put("project", job.label());
            v.put("scope", f.get("scope"));
            if (sub) {
                Supplier s = Optional.ofNullable(number(f.get("supplierId"))).flatMap(suppliers::findById).filter(Supplier::isSubcon).orElseThrow(() -> new IllegalArgumentException("Choose the subcontractor."));
                c.supplierId = s.id; c.partyName = s.name; c.partyEmail = s.email; v.put("address", s.address);
                BigDecimal amount = money(f.get("amount")), dp = money(f.get("dpPct")), ret = money(f.get("retentionPct"));
                // what Accounting already recorded for this subcontractor and job order
                SubconContract k = job == null ? null : subcontracts.findAll().stream().filter(x -> x.supplierId.equals(s.id) && x.jobOrderId.equals(job.id()) && "ACTIVE".equals(x.status)).reduce((a, b) -> b).orElse(null);
                if (k != null) {
                    if (amount == null) amount = k.amount;
                    if (dp == null) dp = k.dpPct;
                    if (ret == null) ret = k.retentionPct;
                    if (blank(v.get("scope"))) v.put("scope", k.scope);
                    if (startDate == null) startDate = k.startDate;
                    if (endDate == null) endDate = k.endDate;
                }
                if (amount != null) v.put("amount", peso(amount));
                if (dp != null) v.put("downpayment", dp.stripTrailingZeros().toPlainString() + "%");
                if (ret != null) v.put("retention", ret.stripTrailingZeros().toPlainString() + "%");
            } else {
                Employee e = Optional.ofNullable(number(f.get("employeeId"))).flatMap(employees::findById).orElseThrow(() -> new IllegalArgumentException("Choose the employee."));
                c.employeeId = e.getId(); c.partyName = e.getFullName(); v.put("address", e.getAddress());
                v.put("position", blank(f.get("position")) ? e.getPosition() : f.get("position")); v.put("department", e.getDepartment() == null ? null : e.getDepartment() + " department");
                BigDecimal pay = money(f.get("pay"));
                boolean monthly = "MONTHLY".equals(f.get("payPer"));
                // rates are only shown to administrators: HR's contract takes the rate on record and shows it as hidden
                if (pay == null || !AccessService.isAdminRole(me.getRole())) { monthly = e.isMonthly(); pay = monthly ? e.getMonthlyRate() : e.getDailyRate(); }
                if (pay != null && pay.signum() > 0) v.put("pay", peso(pay) + (monthly ? " per month" : " per day"));
            }
            var co = settings.company();
            String body = t.body();
            if (!sub && endDate == null && !"PROBATIONARY".equals(t.code())) body = ContractTexts.openEnded(body);
            String boss = blank(f.get("reportsTo")) ? null : cut(f.get("reportsTo"), 160);
            if (!sub) { v.put("reportsTo", boss); if (boss != null) body = ContractTexts.reportsTo(body); }
            v.put("name", c.partyName); v.put("start", startDate == null ? null : LONG.format(startDate)); v.put("end", endDate == null ? null : LONG.format(endDate)); v.put("today", LONG.format(LocalDate.now()));
            v.put("company", co.name); v.put("companyAddress", co.address); v.put("signatory", co.signatory); v.put("signatoryTitle", co.signatoryTitle);
            c.title = t.name(); c.body = ContractTexts.fill(body, v).trim(); c.startDate = startDate; c.endDate = endDate;
            c.number = numbers.nextNumber("hr_contract", "CON"); c.preparedBy = me.getName(); c.preparedById = me.getId();
            contracts.save(c);
            if (!sub && blank(v.get("pay")) && hidesRate(c)) ra.addFlashAttribute("error", c.partyName + " has no rate on record yet. Ask an administrator to complete the pay in this contract.");
            ra.addFlashAttribute("success", c.body.contains(ContractTexts.BLANK) ? "Draft made. Click Edit to complete the blank lines (____)." : "Draft made. Read it before it is signed.");
            return "redirect:/HR/Contracts/" + c.id;
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage()); f.remove("_csrf"); ra.addFlashAttribute("f", f);
            return "redirect:/HR/Contracts/new?party=" + (sub ? "SUBCON" : "EMPLOYEE");
        }
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public String view(@PathVariable Long id, Model model) {
        HrContract c = find(id);
        model.addAttribute("c", c);
        model.addAttribute("job", c.jobOrderId == null ? null : lookups.jobMap().get(c.jobOrderId));
        model.addAttribute("blanks", c.isDraft() && c.body.contains(ContractTexts.BLANK));
        model.addAttribute("link", c.isSent() && !hidesRate(c) ? email.link("/c/" + c.publicToken) : null);
        model.addAttribute("hideRate", hidesRate(c));
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("activePage", "contracts");
        return "hr-contract";
    }

    @GetMapping("/{id}/edit")
    @Transactional(readOnly = true)
    public String edit(@PathVariable Long id, Model model) {
        HrContract c = find(id);
        if (!c.isDraft()) return "redirect:/HR/Contracts/" + id;
        model.addAttribute("c", c);
        if (!model.containsAttribute("typed")) model.addAttribute("typed", hidesRate(c) ? ContractTexts.hideRates(c.body) : c.body);
        model.addAttribute("hideRate", hidesRate(c));
        model.addAttribute("activePage", "contracts");
        return "hr-contract-edit";
    }

    @PostMapping("/{id}")
    @Transactional
    public String save(@PathVariable Long id, @RequestParam(required = false) String title, @RequestParam(required = false) String body, @RequestParam(required = false) String partyEmail,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate, RedirectAttributes ra) {
        HrContract c = find(id);
        String problem = !c.isDraft() ? "This contract was already sent, so it can't be changed. Cancel it and make a new one." : blank(title) ? "Enter the title." : blank(body) ? "The contract is empty."
                : body.length() > 60000 ? "The contract is too long." : startDate != null && endDate != null && endDate.isBefore(startDate) ? "The end date is before the start date." : null;
        if (problem != null) { ra.addFlashAttribute("error", problem); ra.addFlashAttribute("typed", body); return "redirect:/HR/Contracts/" + id + (c.isDraft() ? "/edit" : ""); }
        if (hidesRate(c)) try { body = ContractTexts.restoreRates(c.body, body); }
        catch (IllegalArgumentException e) { ra.addFlashAttribute("error", e.getMessage()); ra.addFlashAttribute("typed", body); return "redirect:/HR/Contracts/" + id + "/edit"; }
        c.title = cut(title, 200); c.body = body.trim(); c.startDate = startDate; c.endDate = endDate; if (c.isSubcontract()) c.partyEmail = blank(partyEmail) ? null : cut(partyEmail, 160);
        contracts.save(c);
        ra.addFlashAttribute("success", "Contract saved.");
        return "redirect:/HR/Contracts/" + id;
    }

    @PostMapping("/{id}/{what}")
    public String act(@PathVariable Long id, @PathVariable String what, @RequestParam(required = false) String reason, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate signedOn, RedirectAttributes ra) {
        HrContract c = find(id);
        User me = auth.getCurrentUser();
        try {
            ra.addFlashAttribute("success", switch (what) {
                case "send" -> "Signed for CBM." + paper.signAndSend(c, me);
                case "remind" -> "Sent again." + paper.tell(c, me);
                case "ask" -> { if (!c.isDraft()) throw new IllegalStateException("This contract was already sent."); if (c.body.contains(ContractTexts.BLANK)) throw new IllegalStateException("The contract still has blank lines (____). Complete them first.");
                    notices.toAdmins("APPROVAL", "Contract to sign: " + c.partyName, c.number + ", " + c.title + " · prepared by " + c.preparedBy, "/HR/Contracts/" + id); yield "The administrators were notified that it is ready to sign."; }
                case "paper" -> { paper.contractOnPaper(c, signedOn, me); yield "Recorded as signed on paper."; }
                case "cancel" -> { paper.cancel(c, reason, me); yield "Contract cancelled. It stays on record."; }
                default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            });
        } catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/HR/Contracts/" + id;
    }

    @PostMapping("/{id}/delete")
    @Transactional
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        HrContract c = find(id);
        if (!c.isDraft()) { ra.addFlashAttribute("error", "A contract that was sent stays on record. Cancel it instead."); return "redirect:/HR/Contracts/" + id; }
        files.removeAll(AttachmentService.Owner.CONTRACT, id);
        contracts.delete(c);
        ra.addFlashAttribute("success", "Draft deleted.");
        return "redirect:/HR/Contracts";
    }

    // ---------------------------------------------------------------- templates

    @GetMapping("/Templates")
    @Transactional(readOnly = true)
    public String templates(@RequestParam(required = false) String code, Model model) {
        List<ContractTexts.Text> all = texts.all();
        model.addAttribute("texts", all);
        model.addAttribute("t", all.stream().filter(x -> x.code().equals(code)).findFirst().orElse(null));
        model.addAttribute("adding", "new".equals(code));
        model.addAttribute("fields", ContractTexts.FIELDS);
        model.addAttribute("activePage", "contracts");
        return "hr-contract-templates";
    }

    @PostMapping("/Templates")
    @Transactional
    public String saveTemplate(@RequestParam(required = false) String code, @RequestParam(required = false) String name, @RequestParam(required = false) String body, @RequestParam(defaultValue = "EMPLOYEE") String party, RedirectAttributes ra) {
        if (blank(name) || blank(body) || body.length() > 60000) { ra.addFlashAttribute("error", "Enter the name and the text of the template."); return "redirect:/HR/Contracts/Templates?code=" + (blank(code) ? "new" : code); }
        ContractTexts.Text old = blank(code) ? null : texts.find(code).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        HrContractTemplate t = old == null || old.own() == null ? new HrContractTemplate() : old.own();
        if (t.id == null) t.code = old != null ? old.code() : "OWN-" + UUID.randomUUID().toString().substring(0, 13);
        t.party = old != null ? old.party() : "SUBCON".equals(party) ? "SUBCON" : "EMPLOYEE";
        t.name = cut(name, 160); t.body = body.trim(); t.updatedBy = auth.getCurrentUser().getName(); t.updatedAt = LocalDateTime.now();
        templates.save(t);
        ra.addFlashAttribute("success", "Template saved. New contracts use this text; contracts already made keep theirs.");
        return "redirect:/HR/Contracts/Templates";
    }

    @PostMapping("/Templates/remove")
    @Transactional
    public String removeTemplate(@RequestParam String code, RedirectAttributes ra) {
        templates.findByCode(code).ifPresent(templates::delete);
        ra.addFlashAttribute("success", "Done. Contracts already made keep their text.");
        return "redirect:/HR/Contracts/Templates";
    }

    private static Long number(String s) { try { return blank(s) ? null : Long.valueOf(s.trim()); } catch (NumberFormatException e) { return null; } }
    private static BigDecimal money(String s) {
        if (blank(s)) return null;
        try { BigDecimal b = new BigDecimal(s.replace(",", "").trim()); if (b.signum() < 0) throw new NumberFormatException(); return b; }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Check the amounts: \"" + s + "\" is not a number."); }
    }
    private static String peso(BigDecimal v) { return "₱" + String.format(Locale.ENGLISH, "%,.2f", v); }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String cut(String s, int n) { String t = s.trim(); return t.length() <= n ? t : t.substring(0, n); }
}
