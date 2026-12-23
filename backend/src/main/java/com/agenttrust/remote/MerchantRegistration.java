package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.*;
import static com.agenttrust.remote.Registration.reference;

import com.agenttrust.evidence.*;
import java.util.*;

final class MerchantRegistration {
    private MerchantRegistration() {}

    static boolean merchant(String role, String action) {
        return "Merchant".equals(role) && Set.of("EXEC_ORDER", "EXEC_PAY").contains(action);
    }

    static boolean permits(
            Intent i,
            Evidence request,
            Evidence run,
            Evidence grant,
            Map<String, String> fields,
            List<Map<String, String>> expected) {
        boolean pay = "EXEC_PAY".equals(i.action());
        reference(request.eventType() == EXEC_REQ && (pay ? "PAY" : "CREATE_ORDER").equals(request.action()));
        if (pay)
            check(
                    run.eventType() == PAYMENT_CONFIRM
                            && request.id().equals(run.parentEventId())
                            && request.requestHash().equals(run.input().get("requestHash")),
                    403,
                    "PAYMENT_TARGET");
        expected.add(request.output());
        fields.put("requestId", request.id().toString());
        fields.put("requestHash", request.requestHash());
        var scope = grant.output();
        var args = request.output();
        return Arrays.asList(scope.get("actions").split(",")).contains(request.action())
                && Registration.orderInScope(scope, List.of(args));
    }
}
