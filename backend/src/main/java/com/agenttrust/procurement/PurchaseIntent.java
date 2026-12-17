package com.agenttrust.procurement;

import com.agenttrust.authorization.Intent;
import com.agenttrust.evidence.Evidence;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The procurement reading of a request: which merchants to compare and, for a purchase, the budget. */
public record PurchaseIntent(Type type, String required, Long maximumBudget) {
    public enum Type {
        SEARCH_PRODUCT,
        UNRESOLVED,
        PURCHASE_PRODUCT
    }

    static final String CATEGORY = "MECHANICAL_KEYBOARD";

    private static final Pattern TEMPLATE =
            Pattern.compile("比较([两三])家商户，(?:购买最低价的同款机械键盘，预算([1-9][0-9]{0,6})元|仅查询同款机械键盘价格|同款机械键盘，合理就行)");

    public static PurchaseIntent parse(String text) {
        var match = TEMPLATE.matcher(text);
        if (!match.matches()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported request");
        String required = match.group(1).equals("两") ? "A,B" : "A,B,C";
        if (match.group(2) != null)
            return new PurchaseIntent(Type.PURCHASE_PRODUCT, required, Long.parseLong(match.group(2)) * 100L);
        return new PurchaseIntent(text.endsWith("合理就行") ? Type.UNRESOLVED : Type.SEARCH_PRODUCT, required, null);
    }

    public List<String> actions() {
        return type == Type.PURCHASE_PRODUCT
                ? List.of("SEARCH", "COMPARE", "CREATE_ORDER", "PAY")
                : List.of("SEARCH", "COMPARE");
    }

    /** The replacement scope once the user approves an order proposed under an unresolved request. */
    public PurchaseIntent approved(Evidence candidate) {
        return new PurchaseIntent(
                Type.PURCHASE_PRODUCT, required, Long.valueOf(candidate.output().get("amountMinor")));
    }

    /** Stored scope. The keys and values match the V1 columns that V4 folded into {@code limits}. */
    public Intent toIntent() {
        var limits = new HashMap<>(Map.of("productCategory", CATEGORY, "currency", "CNY", "maxQuantity", "1"));
        if (maximumBudget != null) limits.put("maxBudgetMinor", maximumBudget.toString());
        return new Intent(type.name(), actions(), limits);
    }
}
