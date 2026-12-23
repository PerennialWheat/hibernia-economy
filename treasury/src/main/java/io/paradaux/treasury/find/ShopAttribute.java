package io.paradaux.treasury.find;

import java.util.Comparator;
import java.util.function.Function;

/**
 * A sortable shop characteristic for {@code /find}. Each carries a display name and a base
 * ascending comparator over {@link FoundShop}; the pipeline composes selected attributes by
 * descending weight and flips direction per {@link SortDirection}. Missing prices always sort
 * last, whichever direction is chosen.
 */
public enum ShopAttribute {
    BUY_PRICE("Buy Price", FoundShop::buyPriceValue),
    SELL_PRICE("Sell Price", FoundShop::sellPriceValue),
    UNIT_BUY_PRICE("Unit Buy Price", FoundShop::unitBuyPrice),
    UNIT_SELL_PRICE("Unit Sell Price", FoundShop::unitSellPrice),
    STOCK("Stock", FoundShop::stockForSort),
    REMAINING_CAPACITY("Remaining Capacity", FoundShop::capacityForSort),
    QUANTITY("Quantity", FoundShop::batchQty),
    DISTANCE("Distance", FoundShop::distanceSquared);

    private final String displayName;
    private final Function<FoundShop, ? extends Comparable<?>> value;
    private final Comparator<FoundShop> ascending;

    ShopAttribute(String displayName, Function<FoundShop, ? extends Comparable<?>> value) {
        this.displayName = displayName;
        this.value = value;
        this.ascending = compare(false);
    }

    public String displayName() {
        return displayName;
    }

    public Comparator<FoundShop> comparator() {
        return ascending;
    }

    public Comparator<FoundShop> comparator(SortDirection direction) {
        return direction == SortDirection.DESCENDING ? compare(true) : ascending;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Comparator<FoundShop> compare(boolean descending) {
        return (a, b) -> {
            Comparable x = value.apply(a);
            Comparable y = value.apply(b);
            if (x == null && y == null) return 0;
            if (x == null) return 1;
            if (y == null) return -1;
            return descending ? y.compareTo(x) : x.compareTo(y);
        };
    }
}
