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
            "/hr/paysheets", "/hr/payrollsettings");
    /** Leave credits and kinds: any administrator. */
    private static final java.util.List<String> ADMIN_PAGES = java.util.List.of("/hr/leave/credits", "/hr/leave/kinds");
    private static final java.util.List<com.asmsi.admin_system.service.FlowService.Step> LOAN_STEPS = java.util.List.of(
            com.asmsi.admin_system.service.FlowService.Step.LOAN_PM, com.asmsi.admin_system.service.FlowService.Step.LOAN_OM,
            com.asmsi.admin_system.service.FlowService.Step.LOAN_CEO);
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

        if (adminOnly(path) && !flows.payroll(user)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Pay sheets, payroll locking and pay rules are only for the people set in Users (Joan and Carl).");
            return false;
        }
        String p = path.toLowerCase();
        if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        for (String a : ADMIN_PAGES) if ((p.equals(a) || p.startsWith(a + "/")) && !AccessService.isAdminRole(user.getRole())) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Leave credits and kinds are set by the administrators.");
            return false;
        }
        if ((p.equals("/accounting/dashboard") || p.equals("/reports/netprofit")) && !flows.can(user, com.asmsi.admin_system.service.FlowService.Step.ACCT_DASHBOARD)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "The accounting dashboard and the net profit report are only for the people set in Users (Carl and Joan).");
            return false;
        }
        if (p.equals("/hr/loans") || p.startsWith("/hr/loans/"))
            for (var s : LOAN_STEPS) if (flows.can(user, s)) return true; // loan approvers may not have the HR module
        boolean leavePage = LEAVE_PAGE.matcher(p).matches(), otPage = OT_PAGE.matcher(p).matches();
        if (leavePage || otPage) {
            boolean approver = flows.canOrAdmin(user, leavePage ? com.asmsi.admin_system.service.FlowService.Step.LEAVE_APPROVE
                    : com.asmsi.admin_system.service.FlowService.Step.OT_APPROVE);
            if (approver) return true; // opens the page even without the HR module
            if (LEAVE_DECISION.matcher(p).matches() || OT_DECISION.matcher(p).matches()) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "Leave and overtime are approved by the people set in Users.");
                return false;
            }
        }
        var mine = accessService.current(user, request.getSession(false));
        if (mine.can(module) && !mine.opens(path)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "This page is switched off for you. An administrator can change it in Users or Department Access.");
            return false;
        }
        if (mine.can(module)) return true;
        response.sendError(HttpServletResponse.SC_FORBIDDEN, "Your access does not include " + module.getLabel() + ".");
        return false;
    }
}
