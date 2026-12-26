package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.NoticeRepository;
import com.asmsi.admin_system.service.NoticeService;
import com.asmsi.admin_system.service.Pager;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** The notification bell in the top bar, and the page with all of a person's notifications. */
@Controller
@RequestMapping("/Notifications")
public class NoticeController {

    private final NoticeService notices;
    private final NoticeRepository repo;

    public NoticeController(NoticeService notices, NoticeRepository repo) { this.notices = notices; this.repo = repo; }

    /** The number on the bell, checked by the page now and then. */
    @GetMapping("/count")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> count(@AuthenticationPrincipal User me) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("count", notices.badge(me), "alerts", notices.hasOtherAlerts(me)));
    }

    /** What the bell shows when it is opened. */
    @GetMapping("/panel")
    public String panel(@AuthenticationPrincipal User me, Model model) {
        model.addAttribute("alerts", notices.alerts(me));
        model.addAttribute("notices", notices.latest(me));
        model.addAttribute("unread", notices.unread(me));
        return "fragments/bell :: panel";
    }

    @GetMapping
    public String page(@AuthenticationPrincipal User me, @RequestParam(required = false) String page, HttpServletRequest request, Model model) {
        var loaded = Pager.load(page, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")), p -> repo.findByUserId(me.getId(), p));
        model.addAttribute("rows", loaded.getContent());
        model.addAttribute("pager", Pager.of(request, loaded));
        model.addAttribute("alerts", notices.alerts(me));
        model.addAttribute("unread", notices.unread(me));
        model.addAttribute("activePage", "notifications");
        return "notifications";
    }

    /** Marks one notification read; the bell sends this when it is clicked (the link itself goes to its page). */
    @PostMapping("/{id}/read")
    @ResponseBody
    public ResponseEntity<Void> read(@AuthenticationPrincipal User me, @PathVariable Long id) {
        notices.open(id, me);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/read-all")
    public ResponseEntity<Void> readAll(@AuthenticationPrincipal User me, @RequestHeader(value = "X-Requested-With", required = false) String ajax,
                                        HttpServletRequest request) {
        notices.readAll(me);
        if ("fetch".equals(ajax)) return ResponseEntity.noContent().build();
        return ResponseEntity.status(303).location(java.net.URI.create(request.getContextPath() + "/Notifications")).build();
    }
}
