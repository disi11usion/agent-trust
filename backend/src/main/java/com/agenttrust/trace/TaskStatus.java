package com.agenttrust.trace;

/** Lifecycle of a task row; values mirror the {@code tasks.status} CHECK constraint. */
enum TaskStatus {
    CREATED,
    PENDING_CONFIRMATION,
    AUTHORIZED,
    RUNNING,
    WAITING_APPROVAL,
    COMPLETED,
    DENIED,
    FAILED,
    CANCELLED
}
