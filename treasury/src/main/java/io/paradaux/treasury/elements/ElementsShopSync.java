package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.EconomyService;
import com.tac5studios.elementsvault.shop.OfferStock;
import com.tac5studios.elementsvault.shop.ShopInfo;
import com.tac5studios.elementsvault.shop.ShopOffer;
import com.tac5studios.elementsvault.shop.ShopPosition;
import com.tac5studios.elementsvault.shop.ShopRegistry;
import com.tac5studios.elementsvault.shop.ShopSource;
import com.tac5studios.elementsvault.shop.StockSnapshot;
import io.paradaux.treasury.api.MarketApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.api.market.ChestShopShopRecord;
import io.paradaux.treasury.mappers.ShopQueryMapper.OfferStockRow;
import io.paradaux.treasury.mappers.ShopQueryMapper;
import io.paradaux.treasury.internal.api.MarketApiImpl;
import io.paradaux.treasury.internal.model.config.ElementsConfiguration;
import io.paradaux.treasury.mappers.ChestShopMarketMapper.StockWrite;
import io.paradaux.treasury.services.cache.AccountRedirectCache;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.api.market.ShopLocation;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import net.minecraft.world.item.ItemStack;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mirrors Elements shops into the chestshop_shop registry and keeps multi-offer rows in step.
 * Structural changes are event-driven ({@link #syncShopById}); live stock changes use
 * {@link #syncStock(ShopInfo)} and a lightweight stock-only fallback sweep ({@link #tickStock})
 * for container edits that Elements cannot observe (hoppers, direct chest edits).
 */
public final class ElementsShopSync {

    private final TreasuryApi api;
    private final MarketApi market;
    private final ShopQueryMapper shopQueryMapper;
    private final ChestShopMarketMapper marketMapper;
    private final ElementsSaleHandler saleHandler;
    private final AccountRedirectCache redirects;
    private final MarketWriter writer;
    private final ElementsConfiguration config;
    private final Map<ShopKey, Map<String, StockWrite>> snapshots = new HashMap<>();
    private final Map<ShopKey, UUID> owners = new HashMap<>();
    // Only reuse metadata for the next dirty read. Inventory is always read live.
    private final Map<ShopKey, ShopInfo> changedShops = new HashMap<>();
    private final StockSchedule<ShopKey> schedule = new StockSchedule<>();
    private long redirectRevision;
    private int retryTicks;
    private final Map<ShopPosition, Object> removals = new HashMap<>();
    private final Map<ShopKey, Publication> publishing = new ConcurrentHashMap<>();
    private final Set<ShopPosition> pendingRemovals = new HashSet<>();
    // Suspended listings stay scheduled. Never remove the Elements shop or disturb its till.
    private final Set<ShopKey> suspended = new HashSet<>();
    private final Set<ShopKey> retries = new HashSet<>();
    private final Map<ShopKey, Integer> lastRedirects = new ConcurrentHashMap<>();
    private final Map<ShopKey, ShopPosition> lastPositions = new ConcurrentHashMap<>();

    public ElementsShopSync(TreasuryApi api, MarketApi market, ShopQueryMapper shopQueryMapper,
                            ChestShopMarketMapper marketMapper, ElementsSaleHandler saleHandler, AccountRedirectCache redirects,
                            MarketWriter writer, ElementsConfiguration config) {
        this.writer = writer;
        this.config = config;
        this.redirects = redirects;
        this.api = api;
        this.market = market;
        this.shopQueryMapper = shopQueryMapper;
        this.marketMapper = marketMapper;
        this.saleHandler = saleHandler;
    }

    /** Reconcile the current session on startup or an Elements reload. */
    public void syncAll() {
        Optional<EconomyService> eco = EconomyAPI.get();
        if (eco.isEmpty()) return;
        Optional<ShopRegistry> registryOpt = eco.get().shopRegistry();
        if (registryOpt.isEmpty()) return;
        ShopRegistry registry = registryOpt.get();
        List<ShopInfo> shops = registry.all();
        // Clear stale position hints before processing moves or swaps. A failed
        // load cannot prove absence, even for shops remembered from this session.
        schedule.clear();
        changedShops.clear();
        // A reload invalidates position-based retries. Only a complete snapshot
        // can authorize retiring an absent listing from a previous registry.
        publishing.clear();
        removals.clear();
        pendingRemovals.clear();
        suspended.clear();
        retries.clear();
        snapshots.values().forEach(rows -> rows.values().forEach(row -> writer.forget(row.token())));
        snapshots.clear();
        owners.clear();
        lastPositions.clear();
        lastRedirects.clear();
        // Keep only IDs for deferred work. Refresh reads the live offer, owner and inventory.
        for (ShopInfo shop : shops) {
            if (shop.positions().isEmpty()) continue;
            ShopKey key = key(shop);
            lastPositions.put(key, shop.positions().getFirst());
            schedule.rebuild(key);
        }

        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !registry.snapshotComplete(ShopSource.PLAYER)) return;
        Map<String, UUID> worlds = new HashMap<>();
        for (var dimension : server.levelKeys()) {
            worlds.put(ElementsIds.worldName(dimension), ElementsIds.worldUuid(dimension));
        }
        Set<ShopLocation> active = new HashSet<>();
        for (ShopInfo shop : shops) {
            if (shop.positions().isEmpty()) continue;
            ShopPosition main = shop.positions().get(0);
            active.add(new ShopLocation(ElementsIds.worldName(main.dimension()), ElementsIds.worldUuid(main.dimension()),
                    main.pos().getX(), main.pos().getY(), main.pos().getZ()));
        }
        boolean includeServer = registry.snapshotComplete(ShopSource.SERVER);
        writer.submit(() -> {
            retireMissing(worlds, active, includeServer);
            return true;
        }, (ignored, failure) -> {
            if (failure != null) org.slf4j.LoggerFactory.getLogger(ElementsShopSync.class)
                    .warn("Could not reconcile shop locations. Retry on the next registry reload.", failure);
        });
    }

    void retireMissing(Map<String, UUID> worlds, Set<ShopLocation> active, boolean includeServer) {
        for (ShopLocation old : shopQueryMapper.reconciliationCandidates(includeServer)) {
            // Only our dimension-derived UUIDs qualify. Leave Paper and unavailable worlds alone.
            if (old.worldUuid() != null && old.worldUuid().equals(worlds.get(old.world())) && !active.contains(old)) {
                marketMapper.retireMissingOffers(old, includeServer);
            }
        }
    }

    // Changing the source preserves the physical position. Retiring it here
    // could race publication of the new listing.
    void forgetPreviousSource(ShopInfo shop) {
        var previous = new ShopKey(shop.server() ? ShopSource.PLAYER : ShopSource.SERVER, shop.id());
        invalidate(previous);
        lastPositions.remove(previous);
        suspended.remove(previous);
        schedule.forget(previous);
    }

    /** Full structural sync for one shop after a create/link/owner/offer/flag change. */
    public void syncShopById(ShopSource source, String id) {
        Optional<EconomyService> eco = EconomyAPI.get();
        if (eco.isEmpty()) return;
        Optional<ShopRegistry> registryOpt = eco.get().shopRegistry();
        if (registryOpt.isEmpty()) return;
        ShopRegistry registry = registryOpt.get();
        Optional<ShopInfo> shop = source == ShopSource.SERVER ? registry.serverShop(id) : registry.playerShop(id);
        shop.ifPresent(s -> syncShop(s, registry));
    }

    /** Stock-only update for one shop after an Elements trade/refill/vault move. */
    public void syncStock(ShopInfo shop) {
        var key = key(shop);
        if (publishing.containsKey(key)) return;
        changedShops.put(key, shop);
        schedule.changed(key);
    }

    private record ShopKey(ShopSource source, String id) {}

    // Identity matters. A superseded completion must never clear its successor.
    private static final class Publication {
        final long started = System.nanoTime();
    }

    /** Server-thread operator diagnostic. Count current revisions, not superseded worker tasks. */
    String listingStatus() {
        long now = System.nanoTime();
        long oldest = 0;
        for (Publication revision : publishing.values()) oldest = Math.max(oldest, now - revision.started);
        return "Registry: pending listings " + publishing.size() + ", oldest pending listing "
                + oldest / 1_000_000L + " ms, awaiting rebuild " + schedule.awaitingRebuild()
                + ", refresh retries " + retries.size() + ", pending removals " + removals.size()
                + ", removal retries " + pendingRemovals.size();
    }

    public void tickStock() {
        long revision = redirects.revision();
        if (revision != redirectRevision || ++retryTicks >= 400) {
            boolean changed = revision != redirectRevision;
            redirectRevision = revision;
            retryTicks = 0;
            for (ShopPosition pos : Set.copyOf(pendingRemovals)) retirePosition(pos);
            retries.forEach(schedule::changed);
            retries.clear();
            if (changed) owners.forEach((key, owner) -> {
                if (!lastRedirects.containsKey(key) || (changed && lastRedirects.get(key) != redirectId(owner))) {
                    schedule.changed(key);
                }
            });
        }
        schedule.tick(config.getStockRecoverySeconds(), this::refresh);
    }

    private void refresh(ShopKey key) {
        if (publishing.containsKey(key)) return; // Completion always schedules a fresh inventory read.
        var registry = EconomyAPI.get().flatMap(EconomyService::shopRegistry).orElse(null);
        if (registry == null) return;
        var shop = changedShops.remove(key);
        if (shop == null) {
            var current = key.source() == ShopSource.SERVER
                    ? registry.serverShop(key.id()) : registry.playerShop(key.id());
            if (current.isEmpty()) return;
            shop = current.get();
        }
        try {
            if (!lastRedirects.containsKey(key) || lastRedirects.get(key) != redirectFor(shop)) syncShop(shop, registry);
            else {
                var state = ContainerPresence.inspect(shop, registry);
                if (state == ContainerPresence.MISSING) suspend(key, shop.positions().getFirst());
                else if (state == ContainerPresence.PRESENT) syncStock(shop, registry);
            }
        } catch (RuntimeException failure) {
            retries.add(key);
            org.slf4j.LoggerFactory.getLogger(ElementsShopSync.class).warn("Shop refresh failed for {}", key, failure);
        }
    }

    private void suspend(ShopKey key, ShopPosition pos) {
        invalidate(key);
        if (suspended.add(key)) retirePosition(pos);
    }

    private void invalidate(ShopKey key) {
        publishing.remove(key);
        changedShops.remove(key);
        retries.remove(key);
        owners.remove(key);
        lastRedirects.remove(key);
        var rows = snapshots.remove(key);
        if (rows != null) rows.values().forEach(row -> writer.forget(row.token()));
    }

    private int redirectId(UUID owner) {
        Integer value = redirects.get(owner);
        return value == null ? -1 : value;
    }

    private int redirectFor(ShopInfo shop) {
        if (shop.server() || shop.owner() == null || ElementsIds.isAccountUuid(shop.owner())) return -1;
        return redirectId(shop.owner());
    }

    public void syncShop(ShopInfo shop, ShopRegistry registry) {
        ShopKey shopKey = key(shop);
        invalidate(shopKey);
        try {
            writeListing(shopKey, shop, registry);
        } catch (RuntimeException failure) {
            lastRedirects.remove(shopKey);
            retries.add(shopKey);
            org.slf4j.LoggerFactory.getLogger(ElementsShopSync.class)
                    .warn("Will retry registry update for {}", shopKey, failure);
        }
    }

    private void writeListing(ShopKey shopKey, ShopInfo shop, ShopRegistry registry) {
        if (shop.positions().isEmpty()) {
            suspended.remove(shopKey);
            schedule.forget(shopKey);
            ShopPosition previous = lastPositions.remove(shopKey);
            if (previous != null) {
                retirePosition(previous);
            }
            return;
        }
        ShopPosition main = shop.positions().get(0);
        schedule.track(shopKey);
        ShopPosition previous = lastPositions.put(shopKey, main);
        if (previous != null && !previous.equals(main)) {
            suspended.remove(shopKey);
            retirePosition(previous);
        }
        var state = ContainerPresence.inspect(shop, registry);
        if (state == ContainerPresence.MISSING) {
            suspend(shopKey, main);
            return;
        }
        if (state == ContainerPresence.UNKNOWN && suspended.contains(shopKey)) return;
        suspended.remove(shopKey);
        // Never let a delayed removal deactivate a replacement at the same position.
        removals.remove(main);
        pendingRemovals.remove(main);
        String world = ElementsIds.worldName(main.dimension());
        UUID worldUuid = ElementsIds.worldUuid(main.dimension());
        int x = main.pos().getX(), y = main.pos().getY(), z = main.pos().getZ();
        StockSnapshot stock = state == ContainerPresence.PRESENT ? registry.stock(shop).orElse(null) : null;
        if (!shop.server() && shop.owner() != null) owners.put(shopKey, shop.owner());
        boolean allowFree = EconomyAPI.get().map(EconomyService::allowFreePrices).orElse(false);
        var offers = new java.util.ArrayList<Listing>();
        Set<String> currentKeys = new HashSet<>();
        for (ShopOffer offer : shop.offers()) {
            if (!ElementsSaleHandler.treasuryPrice(offer.buyPrice())
                    && !ElementsSaleHandler.treasuryPrice(offer.sellPrice())) continue;
            ItemStack item = offer.item();
            if (item.isEmpty()) continue;
            ElementsItemMapper.Identity id = ElementsItemMapper.identity(item);
            if (!currentKeys.add(id.itemKey())) continue;
            BigDecimal buyPrice = null;
            BigDecimal sellPrice = null;
            if (shop.open() && offer.buyListed(allowFree) && ElementsSaleHandler.treasuryPrice(offer.buyPrice())) {
                buyPrice = ElementsIds.amount(offer.buyPrice().amount());
            }
            if (shop.open() && offer.sellListed(allowFree) && ElementsSaleHandler.treasuryPrice(offer.sellPrice())) {
                sellPrice = ElementsIds.amount(offer.sellPrice().amount());
            }
            Integer currentStock = null;
            Integer capacity = null;
            boolean measured = false;
            if (stock != null) {
                OfferStock os = stock.offer(offer.key()).orElse(null);
                if (os != null) {
                    measured = true;
                    currentStock = quantity(os, offer.buyPrice() != null);
                    capacity = os.capacity() == Integer.MAX_VALUE ? null : os.capacity();
                }
            }
            offers.add(new Listing(offer.key(), id, buyPrice, sellPrice, Math.max(1, offer.per()),
                    measured, currentStock, capacity));
        }
        boolean complete = shop.offers().stream().noneMatch(offer -> offer.item().isEmpty());
        var listing = new ShopListing(shopKey, world, worldUuid, x, y, z, shop.server(), shop.owner(),
                shop.visible(), shop.hologram(), complete, state, List.copyOf(offers));
        var revision = new Publication();
        publishing.put(shopKey, revision);
        record Published(int redirect, Map<String, StockWrite> rows) {}
        writer.submit(() -> {
            if (publishing.get(shopKey) != revision) return null;
            // The first redirect lookup loads the whole table. Only compare warm entries on tick.
            int redirect = listing.server() || listing.owner() == null || ElementsIds.isAccountUuid(listing.owner())
                    ? -1 : redirectId(listing.owner());
            return new Published(redirect, publish(listing));
        }, (published, failure) -> {
            if (!publishing.remove(shopKey, revision)) return;
            if (failure != null || published == null || published.rows() == null) {
                retries.add(shopKey);
                return;
            }
            if (listing.state() == ContainerPresence.UNKNOWN && published.rows().isEmpty()) {
                // A chunk notification may have arrived while this write was pending.
                suspended.add(shopKey);
                schedule.changed(shopKey);
                return;
            }
            snapshots.put(shopKey, published.rows());
            lastRedirects.put(shopKey, published.redirect());
            schedule.changed(shopKey);
        });
    }

    private record Listing(String key, ElementsItemMapper.Identity item, BigDecimal buy, BigDecimal sell,
                           int per, boolean measured, Integer stock, Integer capacity) {}

    private record ShopListing(ShopKey key, String world, UUID worldUuid, int x, int y, int z, boolean server,
                               UUID owner, boolean visible, boolean hologram, boolean complete,
                               ContainerPresence state, List<Listing> offers) {}

    private Map<String, StockWrite> publish(ShopListing shop) {
        var owner = ownerFields(shop);
        String world = shop.world();
        int x = shop.x(), y = shop.y(), z = shop.z();
        if (!shop.server() && shop.owner() != null && owner.accountId() == null) {
            market.deactivateShop(world, x, y, z);
            return null;
        }
        var previous = new HashMap<String, OfferStockRow>();
        for (var row : shopQueryMapper.activeOffersAt(world, x, y, z)) previous.put(row.itemKey(), row);
        // A restart with an unloaded container must not resurrect a retired listing.
        if (!shop.state().mayPublish(!previous.isEmpty())) return Map.of();
        var rows = new HashMap<String, StockWrite>();
        for (var offer : shop.offers()) {
            var id = offer.item();
            var old = previous.remove(id.itemKey());
            Integer stock = !offer.measured() && old != null ? old.currentStock() : offer.stock();
            Integer capacity = !offer.measured() && old != null ? old.estimatedCapacity() : offer.capacity();
            // Server stock can be unlimited even when payouts use a linked government account.
            var parameters = MarketApiImpl.shopParameters(new ChestShopShopRecord(
                    world, x, y, z, shop.server(),
                    owner.accountId(), owner.accountType(), owner.firmId(), owner.ownerUuid(),
                    id.material(), id.itemKey(), id.itemName(), id.custom(), id.itemData(),
                    offer.buy(), offer.sell(), offer.per(), stock, capacity, shop.worldUuid()));
            UUID token = UUID.randomUUID();
            parameters.put("stockToken", token);
            marketMapper.upsertShop(parameters);
            rows.put(offer.key(), new StockWrite(token, stock, capacity));
        }
        marketMapper.setElementsShopFlags(world, x, y, z, shop.visible(), shop.hologram());
        if (shop.complete()) {
            for (String key : previous.keySet()) market.deactivateShopOffer(world, x, y, z, key);
        }
        return rows;
    }

    /** Update only the live stock/capacity columns of a shop's existing offer rows. */
    private void syncStock(ShopInfo shop, ShopRegistry registry) {
        if (shop.positions().isEmpty()) return;
        StockSnapshot stock = registry.stock(shop).orElse(null);
        if (stock == null) return; // unloaded chunk: keep the last measured stock
        var rows = snapshots.get(key(shop));
        if (rows == null) return;
        for (ShopOffer offer : shop.offers()) {
            StockWrite last = rows.get(offer.key());
            if (last == null) continue;
            OfferStock os = stock.offer(offer.key()).orElse(null);
            if (os == null) continue;
            Integer capacity = os.capacity() == Integer.MAX_VALUE ? null : os.capacity();
            StockWrite next = new StockWrite(last.token(), quantity(os, offer.buyPrice() != null), capacity);
            if (next.equals(last)) continue;
            writer.queue(next);
            rows.put(offer.key(), next);
        }
    }

    static Integer quantity(OfferStock stock, boolean selling) {
        int count = selling ? stock.available() : stock.inShop();
        return count == Integer.MAX_VALUE ? null : count;
    }

    public void deactivate(ShopInfo shop) {
        ShopKey shopKey = key(shop);
        invalidate(shopKey);
        suspended.remove(shopKey);
        schedule.forget(shopKey);
        ShopPosition pos = shop.positions().isEmpty()
                ? lastPositions.remove(shopKey)
                : shop.positions().get(0);
        if (!shop.positions().isEmpty()) lastPositions.remove(shopKey);
        if (pos != null) retirePosition(pos);
    }

    private void retirePosition(ShopPosition pos) {
        var revision = new Object();
        removals.put(pos, revision);
        pendingRemovals.remove(pos);
        String world = ElementsIds.worldName(pos.dimension());
        int x = pos.pos().getX(), y = pos.pos().getY(), z = pos.pos().getZ();
        writer.submit(() -> {
            market.deactivateShop(world, x, y, z);
            return true;
        }, (ignored, failure) -> {
            if (removals.remove(pos, revision) && failure != null) pendingRemovals.add(pos);
        });
    }

    private static ShopKey key(ShopInfo shop) {
        return new ShopKey(shop.source(), shop.id());
    }

    private record OwnerFields(Integer accountId, String accountType, Integer firmId, UUID ownerUuid) {}

    private OwnerFields ownerFields(ShopListing shop) {
        if (shop.server()) {
            // Server shops have no owner line; a per-shop government account assignment is the
            // equivalent of a G: shop owner and is recorded on the registry row when present.
            int assigned = saleHandler.assignedServerAccountId(shop.key().id());
            if (assigned < 0) return new OwnerFields(null, null, null, null);
            Account acc = api.getAccountById(assigned);
            if (acc == null) return new OwnerFields(assigned, null, null, null);
            String type = acc.getAccountType() == null ? null : acc.getAccountType().name();
            Integer firmId = acc.getAccountType() == AccountType.BUSINESS ? firmIdFor(assigned) : null;
            return new OwnerFields(assigned, type, firmId, null);
        }
        if (shop.owner() == null) return new OwnerFields(null, null, null, null);
        int accountId = saleHandler.ownerAccountId(shop.owner());
        if (accountId < 0) return new OwnerFields(null, null, null, null);
        Account acc = api.getAccountById(accountId);
        if (acc == null) return new OwnerFields(accountId, null, null, null);
        String type = acc.getAccountType() == null ? null : acc.getAccountType().name();
        UUID ownerUuid = acc.getAccountType() == AccountType.PERSONAL ? acc.getOwnerUuid() : null;
        Integer firmId = acc.getAccountType() == AccountType.BUSINESS ? firmIdFor(accountId) : null;
        return new OwnerFields(accountId, type, firmId, ownerUuid);
    }

    private Integer firmIdFor(int accountId) {
        if (shopQueryMapper == null) return null;
        try {
            return shopQueryMapper.firmIdForAccount(accountId);
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
