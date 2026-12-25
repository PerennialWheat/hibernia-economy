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
import io.paradaux.treasury.api.ShopQueryApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.api.market.ChestShopShopRecord;
import io.paradaux.treasury.api.market.ShopResult;
import io.paradaux.treasury.mappers.ShopQueryMapper;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import net.minecraft.world.item.ItemStack;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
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
 * {@link #syncStockById} and a lightweight stock-only fallback sweep ({@link #refreshAllStock})
 * for container edits that Elements cannot observe (hoppers, direct chest edits).
 */
public final class ElementsShopSync {

    private final TreasuryApi api;
    private final MarketApi market;
    private final ShopQueryApi shopQuery;
    private final ShopQueryMapper shopQueryMapper;
    private final ElementsSaleHandler saleHandler;
    private final Map<String, ShopPosition> lastPositions = new ConcurrentHashMap<>();

    public ElementsShopSync(TreasuryApi api, MarketApi market, ShopQueryApi shopQuery, ShopQueryMapper shopQueryMapper,
                            ElementsSaleHandler saleHandler) {
        this.api = api;
        this.market = market;
        this.shopQuery = shopQuery;
        this.shopQueryMapper = shopQueryMapper;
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
        // Retire old positions first, including swaps and removals. Never sweep unrelated rows.
        Set<ShopPosition> active = new HashSet<>();
        for (ShopInfo shop : shops) {
            if (!shop.positions().isEmpty()) active.add(shop.positions().get(0));
        }
        for (ShopPosition old : new HashSet<>(lastPositions.values())) {
            if (!active.contains(old)) {
                market.deactivateShop(ElementsIds.worldName(old.dimension()),
                        old.pos().getX(), old.pos().getY(), old.pos().getZ());
            }
        }
        lastPositions.clear();
        for (ShopInfo shop : shops) syncShop(shop, registry);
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
    public void syncStockById(ShopSource source, String id) {
        Optional<EconomyService> eco = EconomyAPI.get();
        if (eco.isEmpty()) return;
        Optional<ShopRegistry> registryOpt = eco.get().shopRegistry();
        if (registryOpt.isEmpty()) return;
        ShopRegistry registry = registryOpt.get();
        Optional<ShopInfo> shop = source == ShopSource.SERVER ? registry.serverShop(id) : registry.playerShop(id);
        shop.ifPresent(s -> syncStock(s, registry));
    }

    /**
     * Fallback stock-only sweep. Hoppers, other mods and direct chest edits do not emit Elements
     * events; this refreshes only current_stock/estimated_capacity, skips unloaded shops, and the
     * mapper skips rows whose values are unchanged.
     */
    public void refreshAllStock() {
        Optional<EconomyService> eco = EconomyAPI.get();
        if (eco.isEmpty()) return;
        Optional<ShopRegistry> registryOpt = eco.get().shopRegistry();
        if (registryOpt.isEmpty()) return;
        ShopRegistry registry = registryOpt.get();
        for (ShopInfo shop : registry.playerShops()) syncStock(shop, registry);
        for (ShopInfo shop : registry.serverShops()) syncStock(shop, registry);
    }

    public void syncShop(ShopInfo shop, ShopRegistry registry) {
        String shopKey = key(shop);
        if (shop.positions().isEmpty()) {
            ShopPosition previous = lastPositions.remove(shopKey);
            if (previous != null) {
                market.deactivateShop(ElementsIds.worldName(previous.dimension()),
                        previous.pos().getX(), previous.pos().getY(), previous.pos().getZ());
            }
            return;
        }
        ShopPosition main = shop.positions().get(0);
        ShopPosition previous = lastPositions.put(shopKey, main);
        if (previous != null && !previous.equals(main)) {
            market.deactivateShop(ElementsIds.worldName(previous.dimension()),
                    previous.pos().getX(), previous.pos().getY(), previous.pos().getZ());
        }
        String world = ElementsIds.worldName(main.dimension());
        UUID worldUuid = ElementsIds.worldUuid(main.dimension());
        int x = main.pos().getX(), y = main.pos().getY(), z = main.pos().getZ();
        StockSnapshot stock = registry.stock(shop).orElse(null);
        OwnerFields owner = ownerFields(shop);
        if (!shop.server() && shop.owner() != null && owner.accountId() == null) return;
        boolean allowFree = EconomyAPI.get().map(EconomyService::allowFreePrices).orElse(false);
        boolean adminShop = shop.server() && saleHandler.assignedServerAccountId(shop.id()) < 0;
        List<ShopResult> existingRows = existingRows(world, x, y, z);
        Map<String, ShopResult> existingByKey = new HashMap<>();
        for (ShopResult row : existingRows) existingByKey.putIfAbsent(row.itemKey(), row);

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
                    currentStock = os.inShop() == Integer.MAX_VALUE ? null : os.inShop();
                    capacity = os.capacity() == Integer.MAX_VALUE ? null : os.capacity();
                }
            }
            if (!measured) {
                // Unloaded player shop: preserve the last known stock instead of wiping it to NULL.
                ShopResult existing = existingByKey.get(id.itemKey());
                if (existing != null) {
                    currentStock = existing.currentStock();
                    capacity = existing.estimatedCapacity();
                }
            }
            market.upsertShop(new ChestShopShopRecord(
                    world, x, y, z, adminShop,
                    owner.accountId(), owner.accountType(), owner.firmId(), owner.ownerUuid(),
                    id.material(), id.itemKey(), id.itemName(), id.custom(), id.itemData(),
                    buyPrice, sellPrice, Math.max(1, offer.per()), currentStock, capacity, worldUuid));
        }
        market.setShopVisibility(world, x, y, z, shop.visible());
        market.setShopHologram(world, x, y, z, shop.hologram());

        // Deactivate offers that no longer exist on this shop.
        for (ShopResult row : existingRows) {
            if (!currentKeys.contains(row.itemKey())) {
                market.deactivateShopOffer(world, x, y, z, row.itemKey());
            }
        }
    }

    /** Update only the live stock/capacity columns of a shop's existing offer rows. */
    private void syncStock(ShopInfo shop, ShopRegistry registry) {
        if (shop.positions().isEmpty()) return;
        StockSnapshot stock = registry.stock(shop).orElse(null);
        if (stock == null) return; // unloaded chunk: keep the last measured stock
        ShopPosition main = shop.positions().get(0);
        String world = ElementsIds.worldName(main.dimension());
        int x = main.pos().getX(), y = main.pos().getY(), z = main.pos().getZ();
        Set<String> seen = new HashSet<>();
        for (ShopOffer offer : shop.offers()) {
            if (!ElementsSaleHandler.treasuryPrice(offer.buyPrice())
                    && !ElementsSaleHandler.treasuryPrice(offer.sellPrice())) continue;
            if (offer.item().isEmpty()) continue;
            String itemKey = ElementsItemMapper.identity(offer.item()).itemKey();
            if (!seen.add(itemKey)) continue;
            OfferStock os = stock.offer(offer.key()).orElse(null);
            if (os == null) continue;
            Integer currentStock = os.inShop() == Integer.MAX_VALUE ? null : os.inShop();
            Integer capacity = os.capacity() == Integer.MAX_VALUE ? null : os.capacity();
            market.updateShopOfferStock(world, x, y, z, itemKey, currentStock, capacity);
        }
    }

    public void deactivate(ShopInfo shop) {
        String shopKey = key(shop);
        ShopPosition pos = shop.positions().isEmpty()
                ? lastPositions.remove(shopKey)
                : shop.positions().get(0);
        if (!shop.positions().isEmpty()) lastPositions.remove(shopKey);
        if (pos == null) return;
        market.deactivateShop(ElementsIds.worldName(pos.dimension()),
                pos.pos().getX(), pos.pos().getY(), pos.pos().getZ());
    }

    private List<ShopResult> existingRows(String world, int x, int y, int z) {
        try {
            List<ShopResult> rows = shopQuery.shopsInChunk(world, x >> 4, z >> 4);
            List<ShopResult> out = new ArrayList<>();
            for (ShopResult row : rows) {
                if (row.signX() == x && row.signY() == y && row.signZ() == z && world.equals(row.world())) {
                    out.add(row);
                }
            }
            return out;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private static String key(ShopInfo shop) {
        return shop.source().name() + ":" + shop.id();
    }

    private record OwnerFields(Integer accountId, String accountType, Integer firmId, UUID ownerUuid) {}

    private OwnerFields ownerFields(ShopInfo shop) {
        if (shop.server()) {
            // Server shops have no owner line; a per-shop government account assignment is the
            // equivalent of a G: shop owner and is recorded on the registry row when present.
            int assigned = saleHandler.assignedServerAccountId(shop.id());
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
