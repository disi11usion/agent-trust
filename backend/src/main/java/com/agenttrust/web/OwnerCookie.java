package com.agenttrust.web;

import com.agenttrust.evidence.Canonical;
import jakarta.servlet.http.HttpServletResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.server.ResponseStatusException;

/** Local bearer cookie that scopes tasks to one browser. Not production authentication. */
public final class OwnerCookie {
    public static final String NAME = "agent_trust_owner";

    private OwnerCookie() {}

    /** Hashes a cookie value into the owner id stored on tasks. */
    public static String owner(String token) {
        if (token == null || !token.matches("[0-9a-f]{64}")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return Canonical.hash("owner", token);
    }

    /** Returns the existing token, or issues a new one on the response. */
    public static String ensure(String token, HttpServletResponse response, boolean demo) {
        if (token != null) return token;
        String issued = HexFormat.of().formatHex(new SecureRandom().generateSeed(32));
        response.addHeader(
                HttpHeaders.SET_COOKIE,
                ResponseCookie.from(NAME, issued)
                        .path("/api")
                        .httpOnly(true)
                        .secure(demo)
                        .sameSite("Strict")
                        .maxAge(Duration.ofDays(demo ? 1 : 7))
                        .build()
                        .toString());
        return issued;
    }
}
