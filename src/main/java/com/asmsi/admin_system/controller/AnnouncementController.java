package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.AnnouncementService;
import com.asmsi.admin_system.service.AttachmentService;
import com.asmsi.admin_system.service.AuthUtil;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Pop-up announcements.
 *  - Everyone signed in: /announcements/feed (what to show), /announcements/{id}/ok and the picture.
 *  - Administrators: /Admin/Announcements (SecurityConfig lets only them open /Admin/**).
 */
@Controller
public class AnnouncementController {

    private static final String ADMIN = "/Admin/Announcements";

    private final AnnouncementService service;
    private final AuthUtil auth;

    public AnnouncementController(AnnouncementService service, AuthUtil auth) { this.service = service; this.auth = auth; }

    // ------------------------------------------------------------------ everyone

    @GetMapping("/announcements/feed")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> feed() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("items", service.pendingFor(auth.getCurrentUser())));
    }

    @PostMapping("/announcements/{id}/ok")
    @ResponseBody
    public Map<String, Object> okay(@PathVariable Long id, @RequestParam(defaultValue = "0") int revision) {
        service.acknowledge(id, revision, auth.getCurrentUser());
        return Map.of("ok", true);
    }

    @GetMapping("/announcements/{id}/picture")
    public ResponseEntity<byte[]> picture(@PathVariable Long id) {
        AttachmentService.Download d = service.picture(id, auth.getCurrentUser()).orElse(null);
        if (d == null) return ResponseEntity.notFound().build();
        if (d.url() != null) return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(d.url())).build();
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, max-age=86400").header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(d.file().contentType)).body(d.bytes());
    }

    // ------------------------------------------------------------------ administrators

    @GetMapping(ADMIN)
    public String manage(Model model) {
        model.addAttribute("activePage", "announcements");
        model.addAttribute("rows", service.overview());
        model.addAttribute("departments", service.departmentNames());
        return "announcements";
    }

    @GetMapping(ADMIN + "/{id}")
    @ResponseBody
    public ResponseEntity<?> one(@PathVariable Long id) { return answer(() -> service.forEdit(id)); }

    @GetMapping(ADMIN + "/{id}/responses")
    @ResponseBody
    public ResponseEntity<?> responses(@PathVariable Long id) { return answer(() -> service.responses(id)); }

    @GetMapping(ADMIN + "/{id}/responses.csv")
    public ResponseEntity<byte[]> responsesCsv(@PathVariable Long id) {
        AnnouncementService.Responses r;
        try { r = service.responses(id); } catch (IllegalArgumentException e) { return ResponseEntity.notFound().build(); }
        StringBuilder sb = new StringBuilder("\uFEFFStatus,Name,Username,Department,Pressed Okay at\r\n");
        r.okayed().forEach(p -> line(sb, "Okay", p));
        r.waiting().forEach(p -> line(sb, "Not yet", p));
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"announcement-" + id + "-responses.csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping(ADMIN + "/save")
    @ResponseBody
    public ResponseEntity<?> save(@RequestParam(required = false) Long id,
                                  @RequestParam(defaultValue = "") String title,
                                  @RequestParam(defaultValue = "") String fromOffice,
                                  @RequestParam(defaultValue = "") String body,
                                  @RequestParam(defaultValue = "") String code,
                                  jakarta.servlet.http.HttpServletRequest request,
                                  @RequestParam(defaultValue = "") String startsAt,
                                  @RequestParam(defaultValue = "") String endsAt,
                                  @RequestParam(defaultValue = "true") boolean active,
                                  @RequestParam(defaultValue = "false") boolean askAgain,
                                  @RequestParam(defaultValue = "false") boolean removeImage,
                                  @RequestParam(name = "photo", required = false) MultipartFile photo) {
        String[] audience = request.getParameterValues("audience"); // as sent: a department's name may have a comma in it
        return answer(() -> {
            var d = new AnnouncementService.Draft(id, title, fromOffice, body, code, audience == null ? List.of() : List.of(audience),
                    parse(startsAt, "Show from"), parse(endsAt, "Show until"), active, askAgain, removeImage);
            return Map.of("ok", true, "id", service.save(d, photo, auth.getCurrentUser()).getId());
        });
    }

    @PostMapping(ADMIN + "/{id}/active")
    @ResponseBody
    public ResponseEntity<?> setActive(@PathVariable Long id, @RequestParam boolean active) {
        return answer(() -> { service.setActive(id, active); return Map.of("ok", true); });
    }

    @PostMapping(ADMIN + "/{id}/delete")
    @ResponseBody
    public ResponseEntity<?> delete(@PathVariable Long id) {
        return answer(() -> { service.delete(id); return Map.of("ok", true); });
    }

    // ------------------------------------------------------------------ helpers

    private static LocalDateTime parse(String value, String field) {
        if (value == null || value.isBlank()) return null;
        try { return LocalDateTime.parse(value.strip()); }
        catch (DateTimeParseException e) { throw new IllegalArgumentException("\"" + field + "\" is not a valid date and time."); }
    }

    private static ResponseEntity<?> answer(Callable<Object> work) {
        try { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work.call()); }
        catch (IllegalArgumentException | IllegalStateException e) { return ResponseEntity.badRequest().body(Map.of("error", e.getMessage())); }
        catch (java.io.IOException e) { return ResponseEntity.badRequest().body(Map.of("error", "The picture could not be saved. Please try again.")); }
        catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static void line(StringBuilder sb, String status, AnnouncementService.Person p) {
        sb.append(csv(status)).append(',').append(csv(p.name())).append(',').append(csv(p.username())).append(',')
                .append(csv(p.department())).append(',').append(csv(p.at())).append("\r\n");
    }

    private static String csv(String s) {
        if (s == null) s = "";
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) s = "'" + s; // never a formula in Excel
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
