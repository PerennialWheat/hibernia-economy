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
import java.util.List;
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
        List<FoundShop> found = rows.stream()
                .filter(r -> state.queryWorldUuid() == null
                        || r.worldUuid() == null
                        || state.queryWorldUuid().equals(r.worldUuid()))
                .map(r -> {
                    boolean roomForBatch = r.estimatedCapacity() == null
                            || r.estimatedCapacity() >= Math.max(1, r.batchQty());
                    BigDecimal sellPrice = roomForBatch ? r.sellPrice() : null;
                    BigDecimal balance = null;
                    boolean unlimitedFunds = false;
                    if (sellPrice != null) {
                        Funds funds = funds(r);
                        balance = funds.balance();
                        unlimitedFunds = funds.unlimited();
                        if (sellPrice.signum() > 0
                                && !unlimitedFunds
                                && (balance == null || balance.compareTo(sellPrice) < 0)) {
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

    private Funds funds(ShopResult shop) {
        if (shop.adminShop()) {
            if (shop.shopAccountId() != null) return spendable(shop.shopAccountId());
            if (!saleHandler.serverEconomyConfigured()) return new Funds(null, true);
            return spendable(saleHandler.serverAccountId());
        }
        if (shop.shopAccountId() == null) return new Funds(null, false);
        return spendable(shop.shopAccountId());
    }

    /** Available spending balance for a paying account, matching the sale handler's maxSpend rules. */
    private Funds spendable(int accountId) {
        Account account = api.getAccountById(accountId);
        if (account == null) return new Funds(null, false);
        if (account.getAccountType() == AccountType.SYSTEM) return new Funds(null, true);
        BigDecimal balance = api.getBalanceByAccountId(accountId);
        if (account.isAllowOverdraft()) {
            BigDecimal limit = account.getCreditLimit();
            if (limit != null && limit.signum() < 0) return new Funds(null, true);
            if (limit != null) balance = balance.add(limit.max(BigDecimal.ZERO));
        }
        return new Funds(balance, false);
    }
}
