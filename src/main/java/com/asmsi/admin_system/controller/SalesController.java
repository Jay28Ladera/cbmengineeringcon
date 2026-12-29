package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.*;
import com.asmsi.admin_system.repository.*;
import com.asmsi.admin_system.service.*;
import com.asmsi.admin_system.website.WebsiteContent;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** The Sales menu: prospects, what was done to win them, and the weekly, monthly and yearly report. */
@Controller
@RequestMapping("/Sales")
public class SalesController {

    private final SalesLeadRepository leads;
    private final SalesActivityRepository activities;
    private final SalesReportRepository written;
    private final InquiryRepository inquiries;
    private final SalesService sales;
    private final WebsiteContent web;
    private final NoticeService notices;
    private final AuthUtil auth;

    public SalesController(SalesLeadRepository leads, SalesActivityRepository activities, SalesReportRepository written, InquiryRepository inquiries, SalesService sales, WebsiteContent web, NoticeService notices, AuthUtil auth) {
        this.leads = leads; this.activities = activities; this.written = written; this.inquiries = inquiries; this.sales = sales; this.web = web; this.notices = notices; this.auth = auth;
    }

    private SalesLead find(Long id) { return leads.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)); }

    // ---------------------------------------------------------------- prospects

    @GetMapping
    @Transactional(readOnly = true)
    public String list(@RequestParam(defaultValue = "open") String show, @RequestParam(defaultValue = "false") boolean mine, Model model) {
        User me = auth.getCurrentUser();
        List<SalesLead> all = leads.findAllByOrderByIdDesc().stream().filter(l -> !mine || me.getId().equals(l.ownerId)).toList();
        LocalDate month = LocalDate.now().withDayOfMonth(1);
        List<SalesLead> open = all.stream().filter(SalesLead::isOpen).toList();
        List<SalesLead> won = all.stream().filter(l -> "WON".equals(l.stage) && l.closedOn != null && !l.closedOn.isBefore(month)).toList();
        List<SalesLead> rows = all.stream().filter(l -> switch (show) { case "due" -> l.isDue(); case "won" -> "WON".equals(l.stage); case "lost" -> "LOST".equals(l.stage); case "all" -> true; default -> l.isOpen(); })
                .sorted(Comparator.comparing((SalesLead l) -> !l.isDue()).thenComparing(l -> l.isDue() ? l.followUpOn : LocalDate.MAX)).limit(500).toList();
        model.addAttribute("rows", rows);
        model.addAttribute("quotes", sales.quotesOf(rows));
        model.addAttribute("openCount", open.size());
        model.addAttribute("openValue", open.stream().map(SalesLead::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        model.addAttribute("dueCount", open.stream().filter(SalesLead::isDue).count());
        model.addAttribute("newCount", all.stream().filter(l -> !l.createdOn.isBefore(month)).count());
        model.addAttribute("wonCount", won.size());
        model.addAttribute("wonValue", won.stream().map(SalesLead::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        model.addAttribute("show", show); model.addAttribute("mine", mine);
        if (!model.containsAttribute("l")) model.addAttribute("l", new SalesLead());
        model.addAttribute("sources", SalesLead.SOURCES);
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("activePage", "sales");
        return "sales";
    }

    @PostMapping
    @Transactional
    public String save(@RequestParam(required = false) Long id, @RequestParam(required = false) String name, @RequestParam(required = false) String contactPerson, @RequestParam(required = false) String phone, @RequestParam(required = false) String email,
                       @RequestParam(required = false) String location, @RequestParam(required = false) String source, @RequestParam(required = false) String need, @RequestParam(required = false) String value,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate followUpOn, @RequestParam(defaultValue = "false") boolean again, RedirectAttributes ra) {
        User me = auth.getCurrentUser();
        SalesLead l = id == null ? new SalesLead() : find(id);
        String back = id == null ? "redirect:/Sales" : "redirect:/Sales/" + id;
        BigDecimal v = null;
        String problem = blank(name) ? "Enter the company or person." : null;
        if (problem == null && !blank(value)) try { v = new BigDecimal(value.replace(",", "").replace("₱", "").trim()); if (v.signum() < 0 || v.precision() - v.scale() > 14) problem = "Check the estimated value."; } catch (NumberFormatException e) { problem = "The estimated value is not a number."; }
        if (problem == null && id == null && !again) {
            SalesLead same = leads.findAllByOrderByIdDesc().stream().filter(x -> x.name.equalsIgnoreCase(name.trim()) && x.isOpen()).findFirst().orElse(null);
            if (same != null) problem = same.name + " is already a prospect of " + same.ownerName + ". Open it instead, or tick \"Another project\".";
        }
        if (problem != null) {
            ra.addFlashAttribute("error", problem);
            SalesLead t = new SalesLead(); t.name = name; t.contactPerson = contactPerson; t.phone = phone; t.email = email; t.location = location; t.source = source; t.need = need; t.value = v; t.followUpOn = followUpOn;
            if (id == null) { ra.addFlashAttribute("l", t); ra.addFlashAttribute("openForm", true); }
            return back;
        }
        l.name = cut(name, 160); l.contactPerson = cut(contactPerson, 160); l.phone = cut(phone, 60); l.email = cut(email, 160); l.location = cut(location, 200); l.source = source != null && SalesLead.SOURCES.contains(source) ? source : null;
        l.need = cut(need, 600); l.value = v; l.followUpOn = l.isOpen() ? followUpOn : null;
        if (id == null) { l.ownerId = me.getId(); l.ownerName = me.getName(); }
        leads.save(l);
        ra.addFlashAttribute("success", id == null ? "Prospect added." : "Saved.");
        return "redirect:/Sales/" + l.id;
    }

    @GetMapping("/{id:\\d+}")
    @Transactional(readOnly = true)
    public String view(@PathVariable Long id, Model model) {
        SalesLead l = find(id);
        model.addAttribute("l", l);
        model.addAttribute("activities", activities.findByLeadIdOrderByDoneOnDescIdDesc(id));
        model.addAttribute("kinds", SalesActivity.KINDS);
        model.addAttribute("stages", SalesLead.STAGES);
        model.addAttribute("sources", SalesLead.SOURCES);
        model.addAttribute("inquiry", l.inquiryId == null ? null : inquiries.findById(l.inquiryId).orElse(null));
        model.addAttribute("quote", sales.quotesOf(List.of(l)).get(id));
        model.addAttribute("services", web.services());
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("activePage", "sales");
        return "sales-lead";
    }

    @PostMapping("/{id:\\d+}/stage")
    @Transactional
    public String stage(@PathVariable Long id, @RequestParam String stage, @RequestParam(required = false) String reason, RedirectAttributes ra) {
        SalesLead l = find(id);
        if (!SalesLead.STAGES.containsKey(stage)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if ("LOST".equals(stage) && blank(reason)) { ra.addFlashAttribute("error", "Write why it was lost. It shows on the report."); return "redirect:/Sales/" + id; }
        boolean was = l.isOpen();
        String before = l.stage;
        l.stage = stage; l.lostReason = "LOST".equals(stage) ? cut(reason, 300) : null;
        if (l.isOpen()) l.closedOn = null; else { if (was || !before.equals(stage)) l.closedOn = LocalDate.now(); l.followUpOn = null; }
        leads.save(l);
        ra.addFlashAttribute("success", "Marked as " + l.getStageLabel().toLowerCase() + ".");
        return "redirect:/Sales/" + id;
    }

    /** Makes the client inquiry a quotation is written from, so nothing is typed twice. */
    @PostMapping("/{id:\\d+}/inquiry")
    @Transactional
    public String inquiry(@PathVariable Long id, @RequestParam(required = false) String fullName, @RequestParam(required = false) String email, @RequestParam(required = false) String phone, @RequestParam(required = false) String projectName,
                          @RequestParam(required = false) String projectLocation, @RequestParam(required = false) String projectDetails, @RequestParam(name = "services", required = false) List<String> services, RedirectAttributes ra) {
        SalesLead l = find(id);
        String problem = l.inquiryId != null && inquiries.existsById(l.inquiryId) ? "This prospect already has an inquiry."
                : blank(fullName) || blank(email) || blank(phone) || blank(projectName) || blank(projectLocation) || blank(projectDetails) ? "Fill in every field. The quotation needs them."
                : services == null || services.isEmpty() ? "Select at least one service needed."
                : inquiries.existsByEmailIgnoreCaseAndProjectNameIgnoreCase(email.trim(), projectName.trim()) ? "An inquiry from this email for this project already exists on the Clients page." : null;
        if (problem != null) { ra.addFlashAttribute("error", problem); return "redirect:/Sales/" + id; }
        Inquiry i = new Inquiry();
        i.setFullName(cut(fullName, 255)); i.setCompany(l.name.equalsIgnoreCase(fullName.trim()) ? null : l.name); i.setEmail(cut(email, 255)); i.setPhone(cut(phone, 255)); i.setServicesNeeded(cut(String.join(", ", services), 1500));
        i.setProjectName(cut(projectName, 255)); i.setProjectLocation(cut(projectLocation, 255)); i.setProjectDetails(cut(projectDetails, 5000)); i.setStatus("NEW");
        inquiries.save(i);
        l.inquiryId = i.getId(); l.stage = "PROPOSAL"; l.closedOn = null; l.lostReason = null;
        if (blank(l.email)) l.email = cut(email, 160);
        if (blank(l.phone)) l.phone = cut(phone, 60);
        leads.save(l);
        notices.toModule(AccessModule.INQUIRY, auth.getCurrentUser(), "INQUIRY", "New inquiry from Sales: " + i.getProjectName() + " — " + l.name, i.getServicesNeeded(), "/Clients");
        ra.addFlashAttribute("success", "Inquiry made. It is now on the Clients page, ready for a quotation.");
        return "redirect:/Sales/" + id;
    }

    @PostMapping("/{id:\\d+}/delete")
    @Transactional
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        SalesLead l = find(id);
        User me = auth.getCurrentUser();
        if (!AccessService.isAdminRole(me.getRole()) && !(me.getId().equals(l.ownerId) && l.createdOn.equals(LocalDate.now()))) { ra.addFlashAttribute("error", "Only an administrator can delete a prospect, or the person who added it on the same day. Mark it as lost instead."); return "redirect:/Sales/" + id; }
        activities.deleteAll(activities.findByLeadIdOrderByDoneOnDescIdDesc(id));
        leads.delete(l);
        ra.addFlashAttribute("success", l.name + " deleted.");
        return "redirect:/Sales";
    }

    // ---------------------------------------------------------------- activities

    @GetMapping("/Activities")
    @Transactional(readOnly = true)
    public String activities(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Model model) {
        if (from == null && to == null) { var m = SalesService.Period.of("month", LocalDate.now()); from = m.from(); to = m.to(); }
        if (from == null) from = to.minusYears(1);
        if (to == null) to = LocalDate.now();
        Map<Long, String> names = new HashMap<>();
        List<SalesLead> all = leads.findAllByOrderByIdDesc();
        all.forEach(l -> names.put(l.id, l.name));
        model.addAttribute("rows", activities.findByDoneOnBetweenOrderByDoneOnDescIdDesc(from, to));
        model.addAttribute("names", names);
        model.addAttribute("openLeads", all.stream().filter(SalesLead::isOpen).sorted(Comparator.comparing(l -> l.name.toLowerCase(Locale.ROOT))).toList());
        model.addAttribute("kinds", SalesActivity.KINDS);
        model.addAttribute("from", from); model.addAttribute("to", to);
        model.addAttribute("today", LocalDate.now());
        User me = auth.getCurrentUser();
        model.addAttribute("mayRemoveAll", AccessService.isAdminRole(me.getRole()));
        model.addAttribute("meId", me.getId());
        model.addAttribute("activePage", "sales-activities");
        return "sales-activities";
    }

    @PostMapping("/Activities")
    @Transactional
    public String log(@RequestParam(required = false) Long leadId, @RequestParam(required = false) String kind, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate doneOn, @RequestParam(required = false) String notes,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate followUpOn, @RequestParam(defaultValue = "false") boolean fromLead, RedirectAttributes ra) {
        User me = auth.getCurrentUser();
        SalesLead l = leadId == null ? null : find(leadId);
        String back = fromLead && l != null ? "redirect:/Sales/" + leadId : "redirect:/Sales/Activities";
        String problem = kind == null || !SalesActivity.KINDS.containsKey(kind) ? "Choose what was done." : doneOn == null || doneOn.isAfter(LocalDate.now()) ? "Enter the date. It can't be after today." : blank(notes) ? "Write what was done and the result." : null;
        if (problem != null) { ra.addFlashAttribute("error", problem); ra.addFlashAttribute("typedNotes", notes); return back; }
        SalesActivity a = new SalesActivity();
        a.leadId = leadId; a.kind = kind; a.doneOn = doneOn; a.notes = cut(notes, 2000); a.byId = me.getId(); a.byName = me.getName();
        activities.save(a);
        if (l != null && l.isOpen()) {
            l.followUpOn = followUpOn;
            if ("NEW".equals(l.stage) && !"MARKETING".equals(kind)) l.stage = "CONTACTED";
            if ("CONTACTED".equals(l.stage) && Set.of("MEETING", "VISIT", "PRESENT").contains(kind)) l.stage = "MEETING";
            leads.save(l);
        }
        ra.addFlashAttribute("success", "Activity saved.");
        return back;
    }

    @PostMapping("/Activities/{id}/delete")
    @Transactional
    public String removeActivity(@PathVariable Long id, RedirectAttributes ra) {
        SalesActivity a = activities.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        User me = auth.getCurrentUser();
        if (!AccessService.isAdminRole(me.getRole()) && !me.getId().equals(a.byId)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only " + a.byName + " or an administrator can remove this.");
        activities.delete(a);
        ra.addFlashAttribute("success", "Activity removed.");
        return "redirect:/Sales/Activities";
    }

    // ---------------------------------------------------------------- reports

    @GetMapping("/Reports")
    @Transactional(readOnly = true)
    public String report(@RequestParam(defaultValue = "week") String period, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on, @RequestParam(required = false) Long person, Model model) {
        User me = auth.getCurrentUser();
        var p = SalesService.Period.of(period, on == null ? LocalDate.now() : on);
        model.addAttribute("r", sales.report(p, person));
        model.addAttribute("p", p);
        model.addAttribute("person", person);
        Map<Long, String> people = new TreeMap<>();
        leads.findAll().forEach(l -> { if (l.ownerId != null) people.put(l.ownerId, l.ownerName); });
        activities.findAll().forEach(a -> { if (a.byId != null) people.put(a.byId, a.byName); });
        model.addAttribute("people", people);
        var all = written.findByPeriodAndStartsOnOrderByByNameAsc(p.kind(), p.from());
        model.addAttribute("written", all.stream().filter(w -> person == null || person.equals(w.byId)).toList());
        model.addAttribute("own", all.stream().filter(w -> w.byId.equals(me.getId())).findFirst().orElseGet(SalesReport::new));
        model.addAttribute("activePage", "sales-reports");
        return "sales-report";
    }

    @PostMapping("/Reports")
    @Transactional
    public String submit(@RequestParam String period, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on, @RequestParam(required = false) String highlights,
                         @RequestParam(required = false) String problems, @RequestParam(required = false) String plans, RedirectAttributes ra) {
        User me = auth.getCurrentUser();
        var p = SalesService.Period.of(period, on);
        String url = "/Sales/Reports?period=" + p.kind() + "&on=" + p.from();
        if (blank(highlights) && blank(problems) && blank(plans)) { ra.addFlashAttribute("error", "Write something on the report first."); return "redirect:" + url; }
        SalesReport w = written.findByPeriodAndStartsOnAndById(p.kind(), p.from(), me.getId()).orElseGet(SalesReport::new);
        boolean first = w.submittedAt == null;
        w.period = p.kind(); w.startsOn = p.from(); w.byId = me.getId(); w.byName = me.getName(); w.highlights = cut(highlights, 3000); w.problems = cut(problems, 3000); w.plans = cut(plans, 3000); w.submittedAt = LocalDateTime.now();
        written.save(w);
        if (first) notices.toAdmins("INFO", p.getTitle() + " sales report from " + me.getName(), p.getLabel(), url);
        ra.addFlashAttribute("success", first ? "Report submitted. The administrators were notified." : "Report updated.");
        return "redirect:" + url;
    }

    @GetMapping("/Reports/excel")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> excel(@RequestParam(defaultValue = "week") String period, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on, @RequestParam(required = false) Long person) throws IOException {
        var p = SalesService.Period.of(period, on == null ? LocalDate.now() : on);
        var r = sales.report(p, person);
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = wb.createCellStyle(), money = wb.createCellStyle(), date = wb.createCellStyle();
            Font f = wb.createFont(); f.setBold(true); bold.setFont(f);
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00")); date.setDataFormat(wb.createDataFormat().getFormat("mmm d, yyyy"));
            List<Object[]> rows = new ArrayList<>();
            rows.add(new Object[]{p.getTitle() + " sales report, " + p.getLabel()}); rows.add(new Object[]{});
            Object[] head = {"", "New prospects", "Activities", "Meetings and visits", "Quotations", "Quoted amount", "Won", "Won amount", "Lost"};
            rows.add(head); r.parts().forEach(l -> rows.add(cells(l))); rows.add(cells(r.total())); rows.add(new Object[]{});
            head = head.clone(); head[0] = "Sales person"; rows.add(head); r.people().forEach(l -> rows.add(cells(l)));
            sheet(wb, "Summary", rows, bold, money, date);
            rows.clear(); rows.add(new Object[]{"Added", "Prospect", "Contact", "Phone", "Email", "Location", "Source", "Need", "Estimated value", "Stage", "Sales person"});
            r.newLeads().forEach(l -> rows.add(new Object[]{l.createdOn, l.name, l.contactPerson, l.phone, l.email, l.location, l.source, l.need, l.value, l.getStageLabel(), l.ownerName}));
            sheet(wb, "New prospects", rows, bold, money, date);
            rows.clear(); rows.add(new Object[]{"Date", "Result", "Prospect", "Amount", "Reason", "Sales person"});
            r.won().forEach(l -> rows.add(new Object[]{l.closedOn, "Won", l.name, l.value, null, l.ownerName})); r.lost().forEach(l -> rows.add(new Object[]{l.closedOn, "Lost", l.name, l.value, l.lostReason, l.ownerName}));
            sheet(wb, "Won and lost", rows, bold, money, date);
            rows.clear(); rows.add(new Object[]{"Date", "Activity", "Prospect", "Notes", "By"});
            r.activities().forEach(a -> rows.add(new Object[]{a.doneOn, a.getKindLabel(), a.leadId == null ? null : r.names().get(a.leadId), a.notes, a.byName}));
            sheet(wb, "Activities", rows, bold, money, date);
            wb.write(out);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"sales-" + p.kind() + "-" + p.from() + ".xlsx\"")
                    .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(out.toByteArray());
        }
    }
    private static Object[] cells(SalesService.Line l) { return new Object[]{l.label(), l.prospects(), l.activities(), l.meetings(), l.quoted(), l.quotedAmount(), l.won(), l.wonAmount(), l.lost()}; }
    private static void sheet(Workbook wb, String name, List<Object[]> rows, CellStyle bold, CellStyle money, CellStyle date) {
        Sheet s = wb.createSheet(name);
        for (int i = 0; i < rows.size(); i++) {
            Row row = s.createRow(i); Object[] v = rows.get(i);
            boolean head = v.length > 1 && v[1] instanceof String && (i == 0 || "New prospects".equals(v[1])) || v.length == 1;
            for (int k = 0; k < v.length; k++) {
                if (v[k] == null) continue;
                Cell c = row.createCell(k);
                if (v[k] instanceof BigDecimal b) { c.setCellValue(b.doubleValue()); c.setCellStyle(money); }
                else if (v[k] instanceof Number n) c.setCellValue(n.doubleValue());
                else if (v[k] instanceof LocalDate d) { c.setCellValue(d); c.setCellStyle(date); }
                else { c.setCellValue(v[k].toString()); if (head) c.setCellStyle(bold); }
            }
        }
        for (int k = 0; k < 11; k++) s.setColumnWidth(k, 20 * 256);
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String cut(String s, int n) { if (blank(s)) return null; String t = s.trim(); return t.length() <= n ? t : t.substring(0, n); }
}
