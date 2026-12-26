package com.asmsi.admin_system.config;

import com.asmsi.admin_system.entity.AccessModule;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.AccessService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Blocks pages a person's department (or custom access) doesn't include, even if they type the
 * URL directly. Hiding the menu items alone isn't enough. Shows the "No access" page (403).
 */
@Component
public class AccessInterceptor implements HandlerInterceptor {

    private final AccessService accessService;

    public AccessInterceptor(AccessService accessService) {
        this.accessService = accessService;
    }

    /**
     * HR pages with pay amounts or payroll decisions: administrators only (Carl and Joan), even when the
     * person has the HR module. HR staff keep employees (without rates), biometrics, time logs,
     * time sheets, holidays and leave filing.
     */
    private static final java.util.List<String> ADMIN_ONLY = java.util.List.of(
            "/hr/paysheets", "/hr/payrollsettings", "/hr/loans", "/hr/leave/credits", "/hr/leave/kinds");
    private static final java.util.regex.Pattern ADMIN_ONLY_ACTIONS = java.util.regex.Pattern.compile(
            "^/hr/payrollperiod/\\d+/(lock|unlock|delete)$");
    /** Approving leave and overtime: the people set in Users (PM, Operations Manager, GM) or an administrator. */
    private static final java.util.regex.Pattern LEAVE_DECISION = java.util.regex.Pattern.compile("^/hr/leave/\\d+/(approve|reject)$");
    private static final java.util.regex.Pattern OT_DECISION = java.util.regex.Pattern.compile("^/hr/otapprovals/\\d+$");
    private static final java.util.regex.Pattern LEAVE_PAGE = java.util.regex.Pattern.compile("^/hr/leave(/\\d+/(approve|reject|cancel))?$");
    private static final java.util.regex.Pattern OT_PAGE = java.util.regex.Pattern.compile("^/hr/otapprovals(/\\d+)?$");

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.asmsi.admin_system.service.FlowService flows;

    static boolean adminOnly(String path) {
        String p = path.toLowerCase();
        if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        for (String a : ADMIN_ONLY) if (p.equals(a) || p.startsWith(a + "/")) return true;
        return ADMIN_ONLY_ACTIONS.matcher(p).matches();
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        AccessModule module = AccessModule.forPath(path);
        if (module == null) return true;

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof User user)) return true; // Spring Security handles sign-in
        // Public quote form posts here without signing in; it's matched by /Clients/public.
        if (path.equalsIgnoreCase("/Clients/public") || path.equalsIgnoreCase("/inquiries/public")) return true;

        if (adminOnly(path) && !AccessService.isAdminRole(user.getRole())) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Rates, pay sheets and payroll approvals are for administrators only.");
            return false;
        }
        String p = path.toLowerCase();
        if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        boolean leavePage = LEAVE_PAGE.matcher(p).matches(), otPage = OT_PAGE.matcher(p).matches();
        if (leavePage || otPage) {
            boolean approver = flows.canOrAdmin(user, leavePage ? com.asmsi.admin_system.service.FlowService.Step.LEAVE_APPROVE
                    : com.asmsi.admin_system.service.FlowService.Step.OT_APPROVE);
            if (approver) return true; // opens the page even without the HR module
            if (LEAVE_DECISION.matcher(p).matches() || OT_DECISION.matcher(p).matches()) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "HR encodes leave and overtime; the person set in Users approves them.");
                return false;
            }
        }
        if (accessService.current(user, request.getSession(false)).can(module)) return true;
        response.sendError(HttpServletResponse.SC_FORBIDDEN, "Your access does not include " + module.getLabel() + ".");
        return false;
    }
}
