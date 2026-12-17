package com.agenttrust.authorization;

import com.agenttrust.evidence.Evidence;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public record Intent(Type type, String required, Long maximumBudget) {
    public enum Type {
        SEARCH_PRODUCT,
        UNRESOLVED,
        PURCHASE_PRODUCT
    }

    private static final Pattern TEMPLATE =
            Pattern.compile("比较([两三])家商户，(?:购买最低价的同款机械键盘，预算([1-9][0-9]{0,6})元|仅查询同款机械键盘价格|同款机械键盘，合理就行)");

    public static Intent parse(String text) {
        var match = TEMPLATE.matcher(text);
        if (!match.matches()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported request");
        String required = match.group(1).equals("两") ? "A,B" : "A,B,C";
        if (match.group(2) != null)
            return new Intent(Type.PURCHASE_PRODUCT, required, Long.parseLong(match.group(2)) * 100L);
        return new Intent(text.endsWith("合理就行") ? Type.UNRESOLVED : Type.SEARCH_PRODUCT, required, null);
    }

    public List<String> actions() {
        return type == Type.PURCHASE_PRODUCT
                ? List.of("SEARCH", "COMPARE", "CREATE_ORDER", "PAY")
                : List.of("SEARCH", "COMPARE");
    }

    public Intent approved(Evidence candidate) {
        return new Intent(
                Type.PURCHASE_PRODUCT, required, Long.valueOf(candidate.output().get("amountMinor")));
    }
}
