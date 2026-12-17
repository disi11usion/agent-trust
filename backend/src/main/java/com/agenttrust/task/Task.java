package com.agenttrust.task;

import java.util.UUID;

public record Task(UUID id, String userId, String originalRequest, TaskStatus status) {}
