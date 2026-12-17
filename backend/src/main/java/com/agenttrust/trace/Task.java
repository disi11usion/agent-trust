package com.agenttrust.trace;

import java.util.UUID;

record Task(UUID id, String userId, String originalRequest, TaskStatus status) {}
