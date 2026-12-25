package com.agenttrust.web;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
final class QueryAccess extends OncePerRequestFilter {
    private final String directory;

    QueryAccess(@Value("${agenttrust.query.dir:}") String directory) {
        this.directory = directory;
    }

    private boolean matches(String app, byte[] supplied) throws IOException {
        var path = Path.of(directory, app);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 66) throw new IOException();
        var token = Files.readString(path).strip();
        if (!token.matches("[0-9a-f]{64}")) throw new IOException();
        return MessageDigest.isEqual(supplied, HexFormat.of().parseHex(token));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var path = request.getRequestURI();
        if (!path.matches("/[a-zA-Z0-9/-]+") || path.contains("//")) {
            response.setStatus(400);
            return;
        }
        if (!path.startsWith("/v1/query")) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("Cache-Control", "private, no-store");
        if (!request.getMethod().equals("GET")) {
            response.setStatus(405);
            return;
        }
        String auth = request.getHeader("Authorization");
        if (directory.isBlank() || auth == null || !auth.matches("Bearer [0-9a-f]{64}")) {
            response.setStatus(401);
            return;
        }
        var supplied = HexFormat.of().parseHex(auth.substring(7));
        // Always check both slots. A broken peer file must not hide a valid match.
        boolean accepted = false;
        boolean unavailable = false;
        for (var app : java.util.List.of("business", "trace")) {
            try {
                accepted |= matches(app, supplied);
            } catch (IOException failure) {
                unavailable = true;
            }
        }
        if (!accepted) {
            response.setStatus(unavailable ? 503 : 401);
            return;
        }
        var owner = request.getHeader("X-Subject");
        if (!path.equals("/v1/query/agents") && (owner == null || !owner.matches("[0-9a-f]{64}"))) {
            response.setStatus(400);
            return;
        }
        chain.doFilter(request, response);
    }
}
