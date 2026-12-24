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
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Mirrors Elements shops into the chestshop_shop registry and keeps multi-offer rows in step. */
public final class ElementsShopSync {

    private final TreasuryApi api;
    private final MarketApi market;
    private final ShopQueryApi shopQuery;
    private final ShopQueryMapper shopQueryMapper;
    private final ElementsSaleHandler saleHandler;

    public ElementsShopSync(TreasuryApi api, MarketApi market, ShopQueryApi shopQuery, ShopQueryMapper shopQueryMapper,
                            ElementsSaleHandler saleHandler) {
        this.api = api;
        this.market = market;
        this.shopQuery = shopQuery;
        this.shopQueryMapper = shopQueryMapper;
        this.saleHandler = saleHandler;
    }

    public void syncAll() {
        Optional<EconomyService> eco = EconomyAPI.get();
        if (eco.isEmpty()) return;
        Optional<ShopRegistry> registryOpt = eco.get().shopRegistry();
        if (registryOpt.isEmpty()) return;
        ShopRegistry registry = registryOpt.get();
        for (ShopInfo shop : registry.playerShops()) syncShop(shop, registry);
        for (ShopInfo shop : registry.serverShops()) syncShop(shop, registry);
    }

    public void syncShopById(ShopSource source, String id) {
        Optional<EconomyService> eco = EconomyAPI.get();
        if (eco.isEmpty()) return;
        Optional<ShopRegistry> registryOpt = eco.get().shopRegistry();
        if (registryOpt.isEmpty()) return;
        ShopRegistry registry = registryOpt.get();
        Optional<ShopInfo> shop = source == ShopSource.SERVER ? registry.serverShop(id) : registry.playerShop(id);
        shop.ifPresent(s -> syncShop(s, registry));
    }

    public void syncShop(ShopInfo shop, ShopRegistry registry) {
        if (shop.positions().isEmpty()) return;
        ShopPosition main = shop.positions().get(0);
        String world = ElementsIds.worldName(main.dimension());
        UUID worldUuid = ElementsIds.worldUuid(main.dimension());
        int x = main.pos().getX(), y = main.pos().getY(), z = main.pos().getZ();
        StockSnapshot stock = registry.stock(shop).orElse(null);
        OwnerFields owner = ownerFields(shop);
        if (!shop.server() && shop.owner() != null && owner.accountId() == null) return;
        boolean allowFree = EconomyAPI.get().map(EconomyService::allowFreePrices).orElse(false);
        boolean adminShop = shop.server() && saleHandler.assignedServerAccountId(shop.id()) < 0;

        Set<String> currentKeys = new HashSet<>();
        for (ShopOffer offer : shop.offers()) {
            ItemStack item = offer.item();
            if (item.isEmpty()) continue;
            ElementsItemMapper.Identity id = ElementsItemMapper.identity(item);
            if (!currentKeys.add(id.itemKey())) continue;
            BigDecimal buyPrice = null;
            BigDecimal sellPrice = null;
            if (shop.open() && offer.buyListed(allowFree) && offer.buyPrice() != null) {
                buyPrice = ElementsIds.amount(offer.buyPrice().amount());
            }
            if (shop.open() && offer.sellListed(allowFree) && offer.sellPrice() != null) {
                sellPrice = ElementsIds.amount(offer.sellPrice().amount());
            }
            Integer currentStock = null;
            Integer capacity = null;
            if (stock != null) {
                OfferStock os = stock.offer(offer.key()).orElse(null);
                if (os != null) {
                    currentStock = os.inShop() == Integer.MAX_VALUE ? null : os.inShop();
                    capacity = os.capacity() == Integer.MAX_VALUE ? null : os.capacity();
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
        try {
            List<ShopResult> rows = shopQuery.shopsInChunk(world, x >> 4, z >> 4);
            for (ShopResult row : rows) {
                if (row.signX() == x && row.signY() == y && row.signZ() == z
                        && world.equals(row.world()) && !currentKeys.contains(row.itemKey())) {
                    market.deactivateShopOffer(world, x, y, z, row.itemKey());
                }
            }
        } catch (RuntimeException ignored) {
            // best effort cleanup; the next full sync retries
        }
    }

    public void deactivate(ShopInfo shop) {
        if (shop.positions().isEmpty()) return;
        ShopPosition main = shop.positions().get(0);
        market.deactivateShop(ElementsIds.worldName(main.dimension()), main.pos().getX(), main.pos().getY(), main.pos().getZ());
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
