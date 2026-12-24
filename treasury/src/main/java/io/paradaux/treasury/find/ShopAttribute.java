package io.paradaux.treasury.find;

import java.util.Comparator;

/**
 * A sortable shop characteristic for {@code /find}. Each carries a display name and a base
 * ascending comparator over {@link FoundShop}; the pipeline composes selected attributes by
 * descending weight and flips direction per {@link SortDirection}. Null-price ordering follows
 * ChestShop: a present price sorts before a missing one ascending, and reversing flips the whole
 * comparator.
 */
public enum ShopAttribute {
    BUY_PRICE("Buy Price", Comparator.comparing(FoundShop::buyPriceValue, ShopAttribute::nullsLastDouble)),
    SELL_PRICE("Sell Price", Comparator.comparing(FoundShop::sellPriceValue, ShopAttribute::nullsLastDouble)),
    UNIT_BUY_PRICE("Unit Buy Price", Comparator.comparing(FoundShop::unitBuyPrice, ShopAttribute::nullsLastDouble)),
    UNIT_SELL_PRICE("Unit Sell Price", Comparator.comparing(FoundShop::unitSellPrice, ShopAttribute::nullsLastDouble)),
    STOCK("Stock", Comparator.comparingLong(FoundShop::stockForSort)),
    REMAINING_CAPACITY("Remaining Capacity", Comparator.comparingLong(FoundShop::capacityForSort)),
    QUANTITY("Quantity", Comparator.comparingInt(FoundShop::batchQty)),
    DISTANCE("Distance", Comparator.comparingLong(FoundShop::distanceSquared));

    private final String displayName;
    private final Comparator<FoundShop> ascending;

    ShopAttribute(String displayName, Comparator<FoundShop> ascending) {
        this.displayName = displayName;
        this.ascending = ascending;
    }

    public String displayName() {
        return displayName;
    }

    public Comparator<FoundShop> comparator() {
        return ascending;
    }

    public Comparator<FoundShop> comparator(SortDirection direction) {
        return direction == SortDirection.DESCENDING ? ascending.reversed() : ascending;
    }

    private static int nullsLastDouble(Double a, Double b) {
        if (a == null && b == null) return 0;
        if (a == null) return 1;
        if (b == null) return -1;
        return a.compareTo(b);
    }
}
