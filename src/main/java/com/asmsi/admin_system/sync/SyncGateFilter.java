package com.asmsi.admin_system.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Keeps the portal closed on the office server while the startup sync runs, so nobody edits records that are about to be
 * compared. Pages show the loading screen (it polls /sync/status and opens by itself); everything else gets 503, which
 * attendance machines answer by sending again later. Runs before Spring Security.
 */
public class SyncGateFilter extends OncePerRequestFilter implements Ordered {

    private static final String[] STATIC = {"/css/", "/js/", "/vendor/", "/images/", "/webjars/", "/favicon"};

    private final SyncStatus status;
    private final ObjectMapper json;
    private final byte[] loadingPage;

    public SyncGateFilter(SyncStatus status, ObjectMapper json) throws IOException {
        this.status = status;
        this.json = json;
        this.loadingPage = StreamUtils.copyToByteArray(new ClassPathResource("sync-loading.html").getInputStream());
    }

    @Override
    public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.equals("/sync/status")) {
            response.setContentType("application/json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setHeader("Cache-Control", "no-store");
            json.writeValue(response.getOutputStream(), status.toMap());
            return;
        }
        if (status.isReady() || isStatic(path)) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        response.setHeader("Retry-After", "5");
        response.setHeader("Cache-Control", "no-store");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String accept = request.getHeader("Accept");
        if ("GET".equalsIgnoreCase(request.getMethod()) && accept != null && accept.contains("text/html")) {
            response.setContentType("text/html");
            response.getOutputStream().write(loadingPage);
        } else {
            response.setContentType("application/json");
            json.writeValue(response.getOutputStream(), Map.of("syncing", true,
                    "message", "The portal is syncing with the website. Please try again in a moment."));
        }
    }

    private static boolean isStatic(String path) {
        for (String prefix : STATIC) if (path.startsWith(prefix)) return true;
        return false;
    }
}
