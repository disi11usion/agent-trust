package com.agenttrust.authorization;

import com.agenttrust.task.Task;
import java.util.List;

/** The scope shown to the user before the first confirmation. */
public record Proposal(Task task, Intent intent, int version, List<String> actions) {
    public static Proposal of(Task task, Intent intent) {
        return new Proposal(task, intent, 1, intent.actions());
    }

    public static Proposal of(Task task) {
        return of(task, Intent.parse(task.originalRequest()));
    }
}
