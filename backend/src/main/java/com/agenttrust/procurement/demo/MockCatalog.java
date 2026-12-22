package com.agenttrust.procurement.demo;

import com.agenttrust.procurement.ProcurementAgents.Query;
import com.agenttrust.procurement.ProcurementAgents.Quote;
import com.agenttrust.runtime.QueryTool;
import java.util.concurrent.atomic.AtomicBoolean;

final class MockCatalog implements QueryTool<Query, Quote> {
    private final Scenario inputs;
    private final boolean unavailable;
    private final AtomicBoolean firstA = new AtomicBoolean(true);

    MockCatalog(Scenario inputs, boolean unavailable) {
        this.inputs = inputs;
        this.unavailable = unavailable;
    }

    @Override
    public Quote invoke(Query query) {
        if (unavailable) return new Quote(query, 0, true);
        if (inputs == Scenario.RETRY_A && query.merchant().equals("A") && firstA.getAndSet(false))
            throw new QueryTool.TimedOut();
        int price = inputs == Scenario.TIED_EXPOSURE
                ? 45000
                : switch (query.merchant()) {
                    case "A" -> 45000;
                    case "B" ->
                        switch (inputs) {
                            case MISSING_B -> 0;
                            case WRONG_CHOICE, OMIT_B -> 42300;
                            case REPRICE_ON_APPROVAL -> query.context().authorizationVersion() == 2 ? 42300 : 46200;
                            default -> 46200;
                        };
                    case "C" -> 46200;
                    default -> throw new IllegalArgumentException("Unknown catalog");
                };
        return new Quote(query, price);
    }
}
