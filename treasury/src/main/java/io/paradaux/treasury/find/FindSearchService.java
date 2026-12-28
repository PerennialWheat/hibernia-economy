package io.paradaux.treasury.find;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.treasury.api.ShopQueryApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.api.market.ShopResult;
import io.paradaux.treasury.api.market.ShopSearchQuery;
import io.paradaux.treasury.elements.ElementsBridge;
import io.paradaux.treasury.elements.ElementsSaleHandler;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Runs a {@code /find} search off the server thread and returns the sorted, filtered results.
 * The registry read (item exact/fuzzy, world, active+visible) happens in {@link ShopQueryApi};
 * shop-type, hide-empty/full, distance and weighted sort happen in {@link FindState#pipeline}.
 */
@Singleton
public final class FindSearchService {

    private final ShopQueryApi shopQuery;
    private final TreasuryApi api;
    private final ElementsSaleHandler saleHandler;

    @Inject
    public FindSearchService(ShopQueryApi shopQuery, TreasuryApi api, ElementsBridge bridge) {
        this.shopQuery = shopQuery;
        this.api = api;
        this.saleHandler = bridge.saleHandler();
    }

    public boolean available() {
        return shopQuery != null;
    }

    public CompletableFuture<List<FoundShop>> find(FindState state) {
        return CompletableFuture.supplyAsync(() -> query(state));
    }

    /** The blocking query + in-memory pipeline. */
    public List<FoundShop> query(FindState state) {
        if (shopQuery == null || state.itemKey() == null || state.itemKey().isBlank()) return List.of();
        List<ShopResult> rows = shopQuery.searchShops(ShopSearchQuery.builder()
                .itemKey(state.itemKey())
                .equivalentItemKeys(state.equivalentKeys())
                .allMatches(true)
                .fuzzy(state.fuzzy())
                .world(state.queryWorld())
                .build());
        var matches = rows.stream()
                .filter(r -> state.queryWorldUuid() == null
                        || r.worldUuid() == null
                        || state.queryWorldUuid().equals(r.worldUuid()))
                .toList();
        // Resolve the server fallback once, and only when an eligible offer uses it.
        boolean fallback = matches.stream().anyMatch(r -> r.adminShop() && r.shopAccountId() == null
                && payableOffer(r) != null);
        Integer serverAccount = fallback ? saleHandler.previewServerAccountId() : null;
        var fundsById = loadFunds(matches, serverAccount);
        List<FoundShop> found = matches.stream()
                .map(r -> {
                    BigDecimal sellPrice = payableOffer(r);
                    BigDecimal balance = null;
                    boolean unlimitedFunds = false;
                    if (sellPrice != null) {
                        Integer payer = payer(r, serverAccount);
                        Funds funds = payer == null
                                ? new Funds(null, r.adminShop()) : fundsById.get(payer);
                        balance = funds.balance();
                        unlimitedFunds = funds.unlimited();
                        if (!unlimitedFunds && (balance == null
                                || (sellPrice.signum() > 0 && balance.compareTo(sellPrice) < 0))) {
                            sellPrice = null;
                        }
                    }
                    if (r.buyPrice() == null && sellPrice == null) return null;
                    return FoundShop.from(r, state.queryWorld(), state.qx(), state.qy(), state.qz(),
                            state.hasPosition(), sellPrice, balance, unlimitedFunds);
                })
                .filter(Objects::nonNull)
                .toList();
        return state.pipeline(found);
    }

    private record Funds(BigDecimal balance, boolean unlimited) {}

    private static BigDecimal payableOffer(ShopResult shop) {
        return shop.estimatedCapacity() == null || shop.estimatedCapacity() >= Math.max(1, shop.batchQty())
                ? shop.sellPrice() : null;
    }

    private static Integer payer(ShopResult shop, Integer serverAccount) {
        return shop.adminShop() && shop.shopAccountId() == null ? serverAccount : shop.shopAccountId();
    }

    // Never cache across requests. Limit SQL parameters even when every result has a different owner.
    private Map<Integer, Funds> loadFunds(List<ShopResult> rows, Integer serverAccount) {
        var ids = new LinkedHashSet<Integer>();
        for (ShopResult row : rows) {
            if (payableOffer(row) == null) continue;
            Integer id = payer(row, serverAccount);
            if (id != null) ids.add(id);
        }
        var funds = new HashMap<Integer, Funds>();
        var owners = List.copyOf(ids);
        final int batchSize = 512;
        for (int start = 0; start < owners.size(); start += batchSize) {
            var batch = owners.subList(start, Math.min(start + batchSize, owners.size()));
            var accounts = api.getAccountsByIds(batch);
            var balances = api.getBalancesByIds(batch);
            for (int id : batch) {
                funds.put(id, spendable(accounts.get(id), balances.getOrDefault(id, BigDecimal.ZERO)));
            }
        }
        return funds;
    }

    /** Available spending balance for a paying account, matching the sale handler's maxSpend rules. */
    private Funds spendable(Account account, BigDecimal balance) {
        if (!saleHandler.canTrade(account)) return new Funds(null, false);
        if (account.getAccountType() == AccountType.SYSTEM) return new Funds(null, true);
        if (account.isAllowOverdraft()) {
            BigDecimal limit = account.getCreditLimit();
            if (limit != null && limit.signum() < 0) return new Funds(null, true);
            if (limit != null) balance = balance.add(limit.max(BigDecimal.ZERO));
        }
        return new Funds(balance, false);
    }
}
