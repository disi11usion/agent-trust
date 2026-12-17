package com.agenttrust.authorization;

import java.util.List;
import java.util.Map;

/**
 * The scope a domain derives from a user's request: an intent type, the actions it would grant, and domain
 * limits such as a budget. Stored as-is in {@code user_intents} and copied into each authorization.
 *
 * @param limits string values only; the database rejects anything else so stored and parsed scopes compare equal
 */
public record Intent(String type, List<String> actions, Map<String, String> limits) {
    public Intent {
        actions = List.copyOf(actions);
        limits = Map.copyOf(limits);
    }
}
