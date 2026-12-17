package com.agenttrust.trace;

import java.util.UUID;

record Decision(
        UUID id,
        UUID eventId,
        String action,
        Verdict decision,
        String reasonCode,
        UUID firstDeviationEventId,
        String requestHash) {}
