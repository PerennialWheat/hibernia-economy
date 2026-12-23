package io.paradaux.treasury.find;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The {@code /find} query model shared across the finder screens. Holds what to search for
 * (item key, fuzzy), where the player is (for distance), the shop-type / hide-empty-full
 * filters, the multi-key sort, and the result page. The registry does the thin item/world
 * filtering; this does shop-type, hide-empty/full, distance and weighted sort in memory.
 */
public final class FindState {

    /** Direction + weight for one selected sort attribute. */
    public static final class SortMeta {
        private SortDirection direction;
        private int weight;

        SortMeta(SortDirection direction, int weight) {
            this.direction = direction;
            this.weight = weight;
        }

        public SortDirection direction() {
            return direction;
        }

        public int weight() {
            return weight;
        }

        void direction(SortDirection d) {
            this.direction = d;
        }

        void weight(int w) {
            this.weight = w;
        }
    }

    private final ItemStack itemStack;
    private final String itemKey;
    private final String itemDisplayName;
    private final UUID queryWorldUuid;
    private final String queryWorld;
    private final int qx, qy, qz;
    private final boolean hasPosition;
    private Set<String> equivalentKeys = Set.of();

    private boolean fuzzy = false;
    private final EnumSet<FindType> shopTypes = EnumSet.allOf(FindType.class);
    private boolean hideEmpty = false;
    private boolean hideFull = false;
    private final EnumMap<ShopAttribute, SortMeta> sort = new EnumMap<>(ShopAttribute.class);

    private List<FoundShop> results = List.of();

    public FindState(ItemStack itemStack, String itemKey, String itemDisplayName, String queryWorld,
                     UUID queryWorldUuid, int qx, int qy, int qz, boolean hasPosition) {
        this.itemStack = itemStack;
        this.itemKey = itemKey;
        this.itemDisplayName = itemDisplayName;
        this.queryWorld = queryWorld;
        this.queryWorldUuid = queryWorldUuid;
        this.qx = qx;
        this.qy = qy;
        this.qz = qz;
        this.hasPosition = hasPosition;
        reset();
    }

    /** Restore defaults: every shop type, every attribute selected ascending at weight 0, no hides. */
    public void reset() {
        shopTypes.clear();
        shopTypes.addAll(EnumSet.allOf(FindType.class));
        sort.clear();
        for (ShopAttribute attribute : ShopAttribute.values()) {
            sort.put(attribute, new SortMeta(SortDirection.ASCENDING, 0));
        }
        hideEmpty = false;
        hideFull = false;
    }

    public ItemStack itemStack() {
        return itemStack;
    }

    public String itemKey() {
        return itemKey;
    }

    public Set<String> equivalentKeys() {
        return equivalentKeys;
    }

    public void setEquivalentKeys(Collection<String> keys) {
        Set<String> others = new HashSet<>(keys);
        others.remove(itemKey);
        this.equivalentKeys = Set.copyOf(others);
    }

    public boolean isSearchedItem(String shopItemKey) {
        return Objects.equals(itemKey, shopItemKey) || equivalentKeys.contains(shopItemKey);
    }

    public String itemDisplayName() {
        return itemDisplayName;
    }

    public UUID queryWorldUuid() {
        return queryWorldUuid;
    }

    public String queryWorld() {
        return queryWorld;
    }

    public boolean hasPosition() {
        return hasPosition;
    }

    public int qx() {
        return qx;
    }

    public int qy() {
        return qy;
    }

    public int qz() {
        return qz;
    }

    public boolean fuzzy() {
        return fuzzy;
    }

    public void setFuzzy(boolean fuzzy) {
        this.fuzzy = fuzzy;
    }

    public Set<FindType> shopTypes() {
        return Collections.unmodifiableSet(shopTypes);
    }

    public void setShopTypes(Collection<FindType> types) {
        shopTypes.clear();
        shopTypes.addAll(types);
    }

    public boolean hideEmpty() {
        return hideEmpty;
    }

    public void setHideEmpty(boolean v) {
        this.hideEmpty = v;
    }

    public boolean hideFull() {
        return hideFull;
    }

    public void setHideFull(boolean v) {
        this.hideFull = v;
    }

    public Map<ShopAttribute, SortMeta> sort() {
        return Collections.unmodifiableMap(sort);
    }

    public SortMeta sortMeta(ShopAttribute attribute) {
        return sort.get(attribute);
    }

    public void select(ShopAttribute attribute, SortDirection direction, int weight) {
        sort.put(attribute, new SortMeta(direction, clampWeight(weight)));
    }

    public void setDirection(ShopAttribute attribute, SortDirection direction) {
        SortMeta meta = sort.get(attribute);
        if (meta != null) meta.direction(direction);
    }

    public void setWeight(ShopAttribute attribute, int weight) {
        SortMeta meta = sort.get(attribute);
        if (meta != null) meta.weight(clampWeight(weight));
    }

    public void deselect(ShopAttribute attribute) {
        sort.remove(attribute);
    }

    private static int clampWeight(int w) {
        return Math.max(0, Math.min(100, w));
    }

    // ---------- quick-action presets ----------

    /** Replace any previous sort/hide choices with a clean preset starting point. */
    private void beginPreset(List<FindType> types) {
        sort.clear();
        setShopTypes(types);
        hideEmpty = false;
        hideFull = false;
    }

    public void presetBuyCheap() {
        beginPreset(List.of(FindType.BUY, FindType.BOTH));
        select(ShopAttribute.UNIT_BUY_PRICE, SortDirection.ASCENDING, 100);
        select(ShopAttribute.DISTANCE, SortDirection.ASCENDING, 99);
        hideEmpty = true;
    }

    public void presetBuyNearby() {
        beginPreset(List.of(FindType.BUY, FindType.BOTH));
        select(ShopAttribute.DISTANCE, SortDirection.ASCENDING, 100);
        select(ShopAttribute.UNIT_BUY_PRICE, SortDirection.ASCENDING, 99);
        hideEmpty = true;
    }

    public void presetSellBest() {
        beginPreset(List.of(FindType.SELL, FindType.BOTH));
        select(ShopAttribute.UNIT_SELL_PRICE, SortDirection.DESCENDING, 100);
        select(ShopAttribute.REMAINING_CAPACITY, SortDirection.DESCENDING, 99);
        select(ShopAttribute.DISTANCE, SortDirection.ASCENDING, 98);
        hideFull = true;
    }

    // ---------- pipeline ----------

    /** Apply hide-full, hide-empty, weighted multi-key sort, then the shop-type filter. */
    public List<FoundShop> pipeline(List<FoundShop> shops) {
        return applyShopTypeFilter(applySort(applyHideEmpty(applyHideFull(shops.stream())))).toList();
    }

    private Stream<FoundShop> applyHideFull(Stream<FoundShop> stream) {
        if (!hideFull) return stream;
        return stream.filter(s -> s.capacity() == null || s.capacity() > 0);
    }

    private Stream<FoundShop> applyHideEmpty(Stream<FoundShop> stream) {
        if (!hideEmpty) return stream;
        return stream.filter(s -> s.stock() == null || s.stock() > 0);
    }

    private Stream<FoundShop> applySort(Stream<FoundShop> stream) {
        Comparator<FoundShop> comparator = buildComparator();
        return comparator == null ? stream : stream.sorted(comparator);
    }

    private Stream<FoundShop> applyShopTypeFilter(Stream<FoundShop> stream) {
        if (shopTypes.isEmpty()) return Stream.empty();
        if (shopTypes.size() < FindType.values().length) {
            return stream.filter(s -> shopTypes.contains(s.shopType()));
        }
        return stream;
    }

    private Comparator<FoundShop> buildComparator() {
        List<Map.Entry<ShopAttribute, SortMeta>> entries = new ArrayList<>(sort.entrySet());
        entries.sort(Comparator.comparingInt((Map.Entry<ShopAttribute, SortMeta> e) -> e.getValue().weight()).reversed());
        Comparator<FoundShop> comparator = null;
        for (Map.Entry<ShopAttribute, SortMeta> e : entries) {
            Comparator<FoundShop> next = e.getKey().comparator(e.getValue().direction());
            comparator = comparator == null ? next : comparator.thenComparing(next);
        }
        return comparator;
    }

    public void setResults(List<FoundShop> results) {
        this.results = List.copyOf(results);
    }

    public List<FoundShop> results() {
        return results;
    }

    public boolean isEmpty() {
        return results.isEmpty();
    }
}
