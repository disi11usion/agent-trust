package com.agenttrust.trace;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Only fixed diagnostic codes cross the API boundary. */
public final class JournalConflict extends ResponseStatusException {
    JournalConflict(String code) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, code);
    }
}
