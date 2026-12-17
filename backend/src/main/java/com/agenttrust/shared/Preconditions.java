package com.agenttrust.shared;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** State guards shared by the write paths. A failed guard is reported as 409 Conflict. */
public final class Preconditions {
    private Preconditions() {}

    public static void require(boolean condition) {
        if (!condition) throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid task or request state");
    }
}
