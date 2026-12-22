package com.agenttrust.procurement.demo;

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
    PRICE_DOWN
}
