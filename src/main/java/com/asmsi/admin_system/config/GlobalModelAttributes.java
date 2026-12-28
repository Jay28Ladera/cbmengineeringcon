package com.asmsi.admin_system.config;

import com.asmsi.admin_system.service.ApprovalsWaiting;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.AccessService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Header and sidebar details for every page.
 *
 * The logged-in {@link User} is already held in the security context, so this reads it from
 * there instead of querying the database. (Previously each page load ran three separate user
 * queries before doing any real work, which was slow against the remote database.)
 * ProfileController refreshes the security context after a profile edit.
 */
@ControllerAdvice
public class GlobalModelAttributes {

    private final AccessService accessService;
    private final com.asmsi.admin_system.repository.QuotationRepository quotations;
    private final com.asmsi.admin_system.admin.SettingsService settings;

    @org.springframework.beans.factory.annotation.Autowired private ApprovalsWaiting approvalsWaiting;
    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.service.AppraisalService appraisals;

    public GlobalModelAttributes(AccessService accessService, com.asmsi.admin_system.repository.QuotationRepository quotations,
                                 com.asmsi.admin_system.admin.SettingsService settings) {
        this.accessService = accessService;
        this.quotations = quotations;
        this.settings = settings;
    }

    @ModelAttribute
    public void addUserAttributes(Model model, HttpServletRequest request) {
        model.addAttribute("allModules", com.asmsi.admin_system.entity.AccessModule.values());
        // Company profile and defaults from Admin › Settings (held in memory), for printouts and forms.
        try {
            model.addAttribute("company", settings.company());
            model.addAttribute("appSettings", settings.app());
        } catch (RuntimeException ignore) { }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof User user)) {
            model.addAttribute("role", "user");
            model.addAttribute("access", java.util.Set.of());
            return;
        }
        String role = blank(user.getRole()) ? "user" : user.getRole();
        String displayName = blank(user.getName()) ? user.getUsername() : user.getName();

        if (!model.containsAttribute("username")) model.addAttribute("username", user.getUsername());
        model.addAttribute("displayName", displayName);
        model.addAttribute("myUserId", user.getId());
        model.addAttribute("profileImageUrl", blank(user.getProfileImageUrl()) ? null : user.getProfileImageUrl());
        model.addAttribute("role", role);
        model.addAttribute("isAdmin", "admin".equalsIgnoreCase(role) || "ceo".equalsIgnoreCase(role));
        model.addAttribute("userInitials", initials(displayName));
        // Module keys this person can open, e.g. ${access.contains('INQUIRY')} in templates (cached per session).
        var mine = accessService.current(user, request.getSession(false));
        model.addAttribute("access", mine.keys());
        model.addAttribute("navOff", mine.admin() ? java.util.Set.of() : mine.off());
        // Sidebar "Approvals" link and its count, for people who approve quotations. The sidebar is not
        // re-drawn on in-app navigation (only the page is), so skip the query then.
        if (!"page".equals(request.getHeader("X-App-Navigation"))) {
            try { model.addAttribute("isRater", appraisals.isRater(user.getId())); } catch (RuntimeException ignore) { }
            try {
                ApprovalsWaiting.Count a = approvalsWaiting.of(user);
                model.addAttribute("myFlow", a.myFlow());
                model.addAttribute("isQuoteApprover", a.approver());
                model.addAttribute("approvalsWaiting", a.waiting());
            } catch (RuntimeException e) {
                model.addAttribute("isQuoteApprover", false);
            }
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String initials(String name) {
        StringBuilder sb = new StringBuilder();
        for (String part : name.trim().split("\\s+")) {
            if (!part.isEmpty() && sb.length() < 2) sb.append(Character.toUpperCase(part.charAt(0)));
        }
        return sb.length() == 0 ? "?" : sb.toString();
    }
}
