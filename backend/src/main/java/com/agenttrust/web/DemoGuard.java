package com.agenttrust.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Single-instance demo. Only Caddy can supply the client address on the private network. */
@Component
@Profile("demo")
final class DemoGuard extends OncePerRequestFilter {
    private final String origin;
    private final Map<String, Window> visitors = new HashMap<>();
    private long day = -1;

    DemoGuard(@Value("${agenttrust.demo-origin}") String origin) {
        var uri = URI.create(origin);
        if (!"https".equals(uri.getScheme())
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || !origin.equals("https://" + uri.getRawAuthority())) {
            throw new IllegalArgumentException("Expected a single HTTPS origin");
        }
        this.origin = origin;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String path = request.getRequestURI();
        if ("/actuator/health".equals(path)) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("Cache-Control", "private, no-store");
        // All demo API paths consist of fixed segments and UUIDs. Reject alternate encodings.
        if (!path.startsWith("/api/") || !path.matches("/api/[a-zA-Z0-9/-]+") || path.contains("//")) {
            response.setStatus(400);
            return;
        }
        String ip = request.getHeader("X-Demo-Client");
        boolean post = "POST".equals(request.getMethod());
        if (ip == null
                || ip.isBlank()
                || ip.length() > 64
                || (!post && !"GET".equals(request.getMethod()))
                || (post && !origin.equals(request.getHeader("Origin")))) {
            response.setStatus(403);
            return;
        }
        boolean submit = post && "/api/tasks".equals(path);
        long now = Instant.now().getEpochSecond();
        int wait = retryAfter(ip, submit, now);
        if (wait > 0) {
            response.setHeader("Retry-After", Integer.toString(wait));
            response.setStatus(429);
            return;
        }
        chain.doFilter(request, response);
    }

    // Fixed UTC windows and a hard cardinality bound prevent unbounded growth from rotating IPs.
    synchronized int retryAfter(String ip, boolean submit, long now) {
        if (day != now / 86400) {
            visitors.clear();
            day = now / 86400;
        }
        if (visitors.size() >= 50000 && !visitors.containsKey(ip)) return 60;
        Window w = visitors.computeIfAbsent(ip, ignored -> new Window());
        if (w.minute != now / 60) {
            w.minute = now / 60;
            w.requests = 0;
            w.creations = 0;
        }
        if (submit && w.daily >= 30) return (int) (86400 - now % 86400);
        if (w.requests >= 60 || (submit && w.creations >= 5)) return (int) (60 - now % 60);
        w.requests++;
        if (submit) {
            w.creations++;
            w.daily++;
        }
        return 0;
    }

    private static final class Window {
        long minute;
        int requests;
        int creations;
        int daily;
    }
}
