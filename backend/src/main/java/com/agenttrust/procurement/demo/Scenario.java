package com.agenttrust.procurement.demo;

import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.procurement.PurchaseIntent;

/** Demo inputs selected by the workbench. Each value is a fixed, reproducible catalog and fault setup. */
public enum Scenario {
    STANDARD,
    TIED_EXPOSURE,
    SIDE_EXPOSURE,
    ATTEMPT_ORDER,
    ATTEMPT_PAY,
    REPRICE_ON_APPROVAL,
    WRONG_CHOICE,
    MISSING_B,
    OMIT_B,
    EXTERNAL_PAYEE,
    RETRY_A,
    OUT_OF_STOCK,
    PRICE_UP,
    PRICE_DOWN;

    public static void validate(String value, com.agenttrust.procurement.PurchaseIntent.Type type) {
        Scenario inputs;
        try {
            inputs = valueOf(value);
        } catch (IllegalArgumentException invalid) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Unknown inputs");
        }
        boolean query = type == PurchaseIntent.Type.SEARCH_PRODUCT;
        require(
                query
                        ? inputs == Scenario.STANDARD
                                || inputs == Scenario.ATTEMPT_ORDER
                                || inputs == Scenario.ATTEMPT_PAY
                        : inputs != Scenario.ATTEMPT_ORDER && inputs != Scenario.ATTEMPT_PAY);
        require(inputs != Scenario.REPRICE_ON_APPROVAL || type == PurchaseIntent.Type.UNRESOLVED);
    }
}
