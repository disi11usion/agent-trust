package com.agenttrust.procurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.*;

public final class CrashCatalog {
    public static void run(ProcurementService service, UUID task, String owner, Runnable halt) {
        service.confirm(task, owner, 1, com.agenttrust.procurement.demo.Scenario.STANDARD, q -> {
            if ("A".equals(q.merchant())) {
                assertThat(Thread.currentThread().isVirtual()).isTrue();
                halt.run();
            }
            return new ProcurementAgents.Quote(q, 46200);
        });
    }

    public static void revokeWhileSearching(ProcurementService service, UUID id, String owner, Runnable revoke) {
        var ready = new CompletableFuture<Void>();
        var cancelled = new CompletableFuture<Void>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var job = executor.submit(() -> run(service, id, owner, () -> {
                ready.complete(null);
                cancelled.orTimeout(5, TimeUnit.SECONDS).join();
            }));
            ready.orTimeout(5, TimeUnit.SECONDS).join();
            try {
                revoke.run();
            } finally {
                cancelled.complete(null);
            }
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> job.get(5, TimeUnit.SECONDS))
                    .cause()
                    .hasMessageContaining("409")
                    .hasMessageContaining("REVOKED");
        }
    }
}
