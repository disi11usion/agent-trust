package com.agenttrust.task;

import java.util.UUID;

/** A user request handled by one action domain; {@code domainId} names the profile that signs its evidence. */
public record Task(UUID id, String userId, String originalRequest, TaskStatus status, String domainId) {}
