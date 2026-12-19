package com.asmsi.admin_system.config;

import com.asmsi.admin_system.service.LoginStepService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** After the password, nothing but the code page opens until the second sign-in step is done. */
public class LoginStepFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute(LoginStepService.PENDING) != null) {
            String p = request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
            boolean open = p.equals("/login/code") || p.equals("/login/code/resend") || p.equals("/login") || p.equals("/logout")
                    || p.equals("/favicon.ico") || p.startsWith("/css/") || p.startsWith("/js/") || p.startsWith("/images/")
                    || p.startsWith("/vendor/") || p.startsWith("/webjars/");
            if (!open) { response.sendRedirect(request.getContextPath() + "/login/code"); return; }
        }
        chain.doFilter(request, response);
    }
}
