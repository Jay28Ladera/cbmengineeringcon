package com.asmsi.admin_system.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.resource.ResourceUrlEncodingFilter;

import java.io.IOException;

/**
 * Static files get a content hash in their address (application.properties), which Spring adds to every
 * link a page writes. Spring looks each link up among the static files, also links to pages such as
 * /Clients/123, and does not remember the misses, so a list of a few thousand rows spent most of its time
 * there. This puts the lookup only on links to static files; every other link is written as it is.
 * It replaces the filter Spring Boot would add (it adds its own only when there is none).
 */
@Configuration
public class StaticUrlFilter {

    static final String[] STATIC = {"/css/", "/js/", "/vendor/", "/images/", "/sounds/", "/webjars/"};

    @Bean
    public FilterRegistrationBean<ResourceUrlEncodingFilter> resourceUrlEncodingFilter() {
        FilterRegistrationBean<ResourceUrlEncodingFilter> r = new FilterRegistrationBean<>(new OnlyStatic());
        r.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
        return r;
    }

    static boolean isStatic(String url, String contextPath) {
        if (url == null) return false;
        String p = contextPath != null && !contextPath.isEmpty() && url.startsWith(contextPath) ? url.substring(contextPath.length()) : url;
        for (String s : STATIC) if (p.startsWith(s)) return true;
        return false;
    }

    static class OnlyStatic extends ResourceUrlEncodingFilter {
        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws ServletException, IOException {
            if (!(request instanceof HttpServletRequest req) || !(response instanceof HttpServletResponse)) { chain.doFilter(request, response); return; }
            String ctx = req.getContextPath();
            // super wraps the response so that encodeURL adds the hash; we wrap that again and call it for static links only
            super.doFilter(request, response, (rq, rs) -> chain.doFilter(rq, new HttpServletResponseWrapper((HttpServletResponse) rs) {
                @Override public String encodeURL(String url) { return isStatic(url, ctx) ? super.encodeURL(url) : url; }
            }));
        }
    }
}
