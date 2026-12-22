package com.agenttrust.web;

import com.agenttrust.remote.MerchantReconciliation;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
class ReconciliationController {
    private final MerchantReconciliation reconciliation;

    ReconciliationController(MerchantReconciliation reconciliation) {
        this.reconciliation = reconciliation;
    }

    @GetMapping("/api/tasks/{id}/reconciliation")
    MerchantReconciliation.Report compare(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return reconciliation.compare(id, OwnerCookie.owner(token));
    }
}
