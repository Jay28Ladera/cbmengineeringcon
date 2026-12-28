package com.asmsi.admin_system.admin;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.AccessService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

/** Uploading many employees (HR) or suppliers (Purchasing) at once, from their own pages. Rates in the file count only for administrators. */
@Controller
public class ListUploadController {

    private static final String SESSION = "upload.rows.";
    private final ImportService imports;

    public ListUploadController(ImportService imports) { this.imports = imports; }

    private static ImportService.Kind kind(String base) { return "Employees".equals(base) ? ImportService.Kind.EMPLOYEES : ImportService.Kind.SUPPLIERS; }
    private static String page(ImportService.Kind k) { return k == ImportService.Kind.EMPLOYEES ? "/HR/Employees" : "/Purchasing/Suppliers"; }

    @GetMapping({"/HR/{list:Employees}/import/template", "/Purchasing/{list:Suppliers}/import/template"})
    public ResponseEntity<byte[]> template(@PathVariable String list) { return csv("template-" + list.toLowerCase() + ".csv", imports.template(kind(list))); }

    @GetMapping("/Purchasing/Suppliers/import/current")
    public ResponseEntity<byte[]> current() { return csv("suppliers-" + LocalDate.now() + ".csv", imports.supplierList()); }

    @GetMapping({"/HR/{list:Employees}/import", "/Purchasing/{list:Suppliers}/import"})
    public String back(@PathVariable String list) { return "redirect:" + page(kind(list)); }

    @PostMapping({"/HR/{list:Employees}/import", "/Purchasing/{list:Suppliers}/import"})
    public String check(@PathVariable String list, @RequestParam(name = "file", required = false) MultipartFile file, @AuthenticationPrincipal User me,
                        HttpSession session, Model model, RedirectAttributes ra) {
        ImportService.Kind k = kind(list);
        try {
            if (file == null || file.isEmpty()) throw new IllegalArgumentException("Choose a CSV or Excel file.");
            List<Map<String, String>> rows = imports.read(k, file.getOriginalFilename(), file.getInputStream());
            boolean dropped = false;
            if (k == ImportService.Kind.EMPLOYEES && !AccessService.isAdminRole(me.getRole()))
                for (Map<String, String> r : rows) dropped |= r.keySet().removeAll(ImportService.PAY_COLUMNS);
            session.setAttribute(SESSION + k.name(), new ArrayList<>(rows));
            ImportService.Preview p = imports.preview(k, rows);
            if (dropped) p = new ImportService.Preview(p.kind(), p.rows(), List.of("Rates, contributions and tax status in the file are left out. An administrator sets those."));
            model.addAttribute("p", p);
            model.addAttribute("kind", k);
            model.addAttribute("fileName", file.getOriginalFilename());
            model.addAttribute("today", LocalDate.now());
            model.addAttribute("backTo", page(k));
            model.addAttribute("applyTo", page(k) + "/import/apply");
            model.addAttribute("activePage", k == ImportService.Kind.EMPLOYEES ? "employees" : "suppliers");
            return "admin-import-preview";
        } catch (Exception e) {
            ra.addFlashAttribute("error", e.getMessage() == null ? "Couldn't read the file." : e.getMessage());
            return "redirect:" + page(k);
        }
    }

    @PostMapping({"/HR/{list:Employees}/import/apply", "/Purchasing/{list:Suppliers}/import/apply"})
    @SuppressWarnings("unchecked")
    public String apply(@PathVariable String list, @AuthenticationPrincipal User me, HttpSession session, RedirectAttributes ra) {
        ImportService.Kind k = kind(list);
        List<Map<String, String>> rows = (List<Map<String, String>>) session.getAttribute(SESSION + k.name());
        if (rows == null) { ra.addFlashAttribute("error", "The checked file expired. Upload it again."); return "redirect:" + page(k); }
        try {
            ImportService.Preview p = imports.apply(k, rows, null, me.getName());
            session.removeAttribute(SESSION + k.name());
            ra.addFlashAttribute("success", p.count("NEW") + " added, " + p.count("UPDATE") + " updated"
                    + (p.count("ERROR") > 0 ? ", " + p.count("ERROR") + " rows with problems skipped" : "") + ".");
        } catch (Exception e) { ra.addFlashAttribute("error", "Nothing was saved: " + e.getMessage()); }
        return "redirect:" + page(k);
    }

    private static ResponseEntity<byte[]> csv(String name, String body) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(("\uFEFF" + body).getBytes(StandardCharsets.UTF_8));
    }
}
