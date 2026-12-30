package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.repository.EmployeeRepository;
import com.asmsi.admin_system.service.AttachmentService;
import com.asmsi.admin_system.service.AuthUtil;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Upload, open and remove files attached to records. Access follows the record's module. */
@Controller
@RequestMapping("/Files")
public class AttachmentController {

    private final AttachmentService attachments;
    private final AuthUtil auth;
    private final EmployeeRepository employees;

    public AttachmentController(AttachmentService attachments, AuthUtil auth, EmployeeRepository employees) {
        this.attachments = attachments; this.auth = auth; this.employees = employees;
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.PettyCashVoucherRepository pettyVouchers;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.inventory.SupplierRepository suppliers;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.accounting.RemittanceRepository remittances;

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.LeaveRequestRepository leaveRequests;

    /** A page with only the files of one record (used for employees, whose details open in a dialog). */
    @GetMapping("/{type}/{id}")
    public String page(@PathVariable String type, @PathVariable Long id, Model model) {
        AttachmentService.Owner o = guard(type);
        model.addAttribute("ownerType", o.name());
        model.addAttribute("ownerId", id);
        model.addAttribute("ownerLabel", switch (o) {
            case EMPLOYEE -> employees.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)).getFullName();
            case PETTY -> pettyVouchers.findById(id).map(v -> v.number + " · " + v.payee + " · ₱" + String.format("%,.2f", v.amount))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            case LEAVE -> leaveRequests.findById(id).map(l -> employees.findById(l.getEmployeeId()).map(e -> e.getFullName()).orElse("(removed)")
                            + " · " + com.asmsi.admin_system.payroll.LeaveService.label(l.getKind()) + " · " + l.getStartDate())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            case TAXFORM -> suppliers.findById(id / 100000).map(s -> s.name + " · Q" + id % 10 + " " + id % 100000 / 10).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            case REMITTANCE -> remittances.findById(id).map(r -> r.number + " · " + r.kind + " · ₱" + String.format("%,.2f", r.amount)).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            default -> o.getLabel();
        });
        model.addAttribute("ownerKind", o.getLabel());
        model.addAttribute("backPath", o.pathFor(id));
        model.addAttribute("activePage", switch (o) { case EMPLOYEE -> "employees"; case PETTY -> "petty-cash"; case LEAVE -> "leave"; default -> "files"; });
        return "files";
    }

    @PostMapping("/{type}/{id}")
    public String upload(@PathVariable String type, @PathVariable Long id, @RequestParam(name = "files", required = false) List<MultipartFile> files,
                         @RequestParam(required = false) String category, @RequestParam(required = false) String note, RedirectAttributes ra) throws IOException {
        AttachmentService.Owner o = guard(type);
        try {
            int n = attachments.add(o, id, files, category, note, auth.getCurrentUser());
            ra.addFlashAttribute("success", n == 1 ? "File attached." : n + " files attached.");
        } catch (IllegalArgumentException | IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:" + home(o, id);
    }

    @GetMapping("/open/{id}")
    public ResponseEntity<byte[]> open(@PathVariable Long id) {
        return send(attachments.open(id, auth.getCurrentUser()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    static ResponseEntity<byte[]> send(AttachmentService.Download d) {
        // Pictures on Cloudinary: send the browser there (the access check above still applies).
        if (d.url() != null) return ResponseEntity.status(HttpStatus.FOUND).location(java.net.URI.create(d.url())).header(HttpHeaders.CACHE_CONTROL, "private, no-store").build();
        var disposition = (d.inline() ? ContentDisposition.inline() : ContentDisposition.attachment()).filename(d.file().fileName, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(d.file().contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(d.bytes());
    }

    /** A small preview of a picture. A file never changes once attached, so the browser may keep it for a day. */
    @GetMapping("/thumb/{id}")
    public ResponseEntity<byte[]> thumb(@PathVariable Long id) {
        var d = attachments.thumb(id, auth.getCurrentUser()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (d.url() != null) return ResponseEntity.status(HttpStatus.FOUND).location(java.net.URI.create(d.url())).header(HttpHeaders.CACHE_CONTROL, "private, max-age=86400").build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(d.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=86400")
                .body(d.bytes());
    }

    @PostMapping("/{id}/remove")
    public String remove(@PathVariable Long id, RedirectAttributes ra) {
        try {
            var a = attachments.remove(id, auth.getCurrentUser());
            ra.addFlashAttribute("success", "Removed " + a.fileName + ".");
            return "redirect:" + home(AttachmentService.owner(a.ownerType), a.ownerId);
        } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/home"; }
    }

    private AttachmentService.Owner guard(String type) {
        AttachmentService.Owner o;
        try { o = AttachmentService.owner(type); } catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND); }
        // Site report photos are added only with their report (JobOrders/{id}/reports).
        if (o == AttachmentService.Owner.SITE_REPORT || o == AttachmentService.Owner.ISSUE || o == AttachmentService.Owner.BILLREQ) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!attachments.canOpen(auth.getCurrentUser(), o)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your access does not include these files.");
        return o;
    }

    private static String home(AttachmentService.Owner o, Long id) {
        return o == AttachmentService.Owner.EMPLOYEE || o == AttachmentService.Owner.LEAVE || o == AttachmentService.Owner.PETTY
                || o == AttachmentService.Owner.REMITTANCE || o == AttachmentService.Owner.TAXFORM || o == AttachmentService.Owner.LOAN ? "/Files/" + o.name() + "/" + id : o.pathFor(id) + "#files";
    }
}
