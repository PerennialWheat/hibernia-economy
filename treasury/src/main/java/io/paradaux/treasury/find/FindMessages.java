package io.paradaux.treasury.find;

import java.util.Map;

/** Built-in English text for the /find screens, used when a server's messages.properties predates a key. */
final class FindMessages {

    private static final Map<String, String> DEFAULTS = Map.ofEntries(
            Map.entry("find.title", "<bold><#aabfff>Find Shops</#aabfff></bold> <#b8b8b8>for</#b8b8b8> {secbegin}{item}{secend}"),
            Map.entry("find.querying", "<#b8b8b8>Searching shops…</#b8b8b8>"),
            Map.entry("find.querying-chat", "{prefix}<#b8b8b8>Searching shops…</#b8b8b8>"),
            Map.entry("find.results.location-hint", "Left-click for coordinates"),
            Map.entry("find.results.preview-hint", "Right-click to preview"),
            Map.entry("find.results.location", "{prefix}Shop in {world} at {x}, {y}, {z}"),
            Map.entry("find.results.menu-title", "Shop results"),
            Map.entry("find.preview.menu-title", "Item preview"),
            Map.entry("find.results.summary", "{count} shops — Page {page}/{pages}"),
            Map.entry("find.toggle.fuzzy", "Include similar items"),
            Map.entry("find.opt.on", "On"),
            Map.entry("find.opt.off", "Off"),
            Map.entry("find.button.buy-cheap", "Buy — cheapest"),
            Map.entry("find.button.buy-nearby", "Buy — nearest"),
            Map.entry("find.button.sell-best", "Sell — best price"),
            Map.entry("find.button.filters", "Filters…"),
            Map.entry("find.button.sorting", "Sorting…"),
            Map.entry("find.button.search", "Search"),
            Map.entry("find.button.save", "Save"),
            Map.entry("find.button.back", "Back"),
            Map.entry("find.button.close", "Close"),
            Map.entry("find.button.prev", "◄ Previous page"),
            Map.entry("find.button.next", "Next page ►"),
            Map.entry("find.filters.title", "<bold><#aabfff>Filters</#aabfff></bold>"),
            Map.entry("find.filter.buy", "Buy shops"),
            Map.entry("find.filter.sell", "Sell shops"),
            Map.entry("find.filter.both", "Buy & sell shops"),
            Map.entry("find.filter.show-empty", "Show empty shops"),
            Map.entry("find.filter.show-full", "Show full shops"),
            Map.entry("find.sort.title", "<bold><#aabfff>Sorting</#aabfff></bold>"),
            Map.entry("find.sort.off", "Off"),
            Map.entry("find.sort.asc", "Ascending"),
            Map.entry("find.sort.desc", "Descending"),
            Map.entry("find.sort.direction", "Direction: {value}"),
            Map.entry("find.sort.priority", "Priority — {attr}"),
            Map.entry("find.sort.priority-hint", "Left-click +5, right-click -5. Shift adds/subtracts 10."),
            Map.entry("find.sort.reset", "Reset this row"),
            Map.entry("find.empty", "{prefix}<#b8b8b8>No shops found for that item.</#b8b8b8>"),
            Map.entry("find.no-search", "{prefix}<#ff9999>Shop search is unavailable right now.</#ff9999>"),
            Map.entry("find.need-item", "{prefix}<#b8b8b8>Hold an item, or use</#b8b8b8> {secbegin}/find <code>{secend}<#b8b8b8>.</#b8b8b8>"),
            Map.entry("find.unknown-item", "{prefix}<#ff9999>Unknown item:</#ff9999> {secbegin}{code}{secend}"),
            Map.entry("find.sort.weight", "Priority: {weight}"),
            Map.entry("find.sort.page", "Page {page} of {pages}")
    );

    private FindMessages() {}

    static String fallback(String key) {
        return DEFAULTS.getOrDefault(key, key);
    }
}