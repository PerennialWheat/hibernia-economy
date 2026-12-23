package io.paradaux.treasury.find;

/** What a shop offers, derived from which of its buy/sell prices are set. */
public enum FindType {
    BUY("Buy"),
    SELL("Sell"),
    BOTH("Buy & Sell");

    private final String displayName;

    FindType(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    public String templateKey() {
        return "shop-template-" + name().toLowerCase(java.util.Locale.ROOT);
    }
}
