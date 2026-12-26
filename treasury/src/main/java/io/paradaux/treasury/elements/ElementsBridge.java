package io.paradaux.treasury.elements;

import com.google.inject.Inject;
import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.event.RegisterCurrencyBackendsEvent;
import com.tac5studios.elementsvault.event.RegisterShopSaleHandlersEvent;
import com.tac5studios.elementsvault.event.ShopAccessEvent;
import com.tac5studios.elementsvault.event.ShopCreateEvent;
import com.tac5studios.elementsvault.event.ShopCreatedEvent;
import com.tac5studios.elementsvault.event.ShopRegistryReloadedEvent;
import com.tac5studios.elementsvault.event.ShopRemovedEvent;
import com.tac5studios.elementsvault.event.ShopSaleEvent;
import com.tac5studios.elementsvault.event.ShopUpdatedEvent;
import com.tac5studios.elementsvault.shop.OfferStock;
import com.tac5studios.elementsvault.shop.ShopInfo;
import com.tac5studios.elementsvault.shop.ShopPosition;
import com.tac5studios.elementsvault.shop.ShopRegistry;
import com.tac5studios.elementsvault.shop.ShopSale;
import com.tac5studios.elementsvault.shop.ShopSaleReceipt;
import com.tac5studios.elementsvault.shop.ShopSource;
import com.tac5studios.elementsvault.shop.StockSnapshot;
import io.paradaux.treasury.api.MarketApi;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.api.market.ChestShopSaleRecord;
import io.paradaux.treasury.internal.model.config.EconomyConfiguration;
import io.paradaux.treasury.internal.model.config.ElementsConfiguration;
import io.paradaux.treasury.find.FindPresentation;
import io.paradaux.treasury.mappers.ShopQueryMapper;
import io.paradaux.treasury.services.cache.AccountRedirectCache;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/** Connects Treasury's ledger to Elements: the Vault backend, sale settlement and the chestshop_* registry mirror. */
public final class ElementsBridge {

    private final TreasuryApi api;
    private final ElementsConfiguration config;
    private final GroupResolver groups;
    private final ServerShopAccounts serverShopAccounts;
    private final ElementsCurrency currency;
    private final ElementsCurrencyBackend backend;
    private final ElementsSaleHandler saleHandler;
    private final ElementsShopSync sync;
    private final MarketWriter writer;
    private final ShopQueryMapper shopQueryMapper;
    private final FindPresentation findPresentation;

    @Inject
    public ElementsBridge(TreasuryApi api, AccountService accounts, LedgerService ledger, AccountRedirectCache redirects, TaxApi taxApi, GroupResolver groups,
                          MarketApi market, ShopQueryMapper shopQueryMapper,
                          ChestShopMarketMapper marketMapper,
                          ElementsConfiguration config, EconomyConfiguration economyConfig,
                          ServerShopAccounts serverShopAccounts, FindPresentation findPresentation) {
        this.api = api;
        this.config = config;
        this.groups = groups;
        io.paradaux.treasury.integration.WorldGuardHook.setPermissionGroups(groups);
        this.serverShopAccounts = serverShopAccounts;
        this.writer = new MarketWriter(marketMapper, net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get()
                .resolve("treasury/pending-sales"));
        this.shopQueryMapper = shopQueryMapper;
        this.findPresentation = findPresentation;
        this.currency = new ElementsCurrency(api, economyConfig.getEconomyFormat());
        this.backend = new ElementsCurrencyBackend(api, accounts, ledger, taxApi, config, currency);
        this.saleHandler = new ElementsSaleHandler(
                api, taxApi, groups, config, currency, backend, serverShopAccounts);
        this.saleHandler.displayWorker(writer);
        this.sync = new ElementsShopSync(api, market, shopQueryMapper, marketMapper, saleHandler, redirects, writer, config);

        NeoForge.EVENT_BUS.addListener(this::onRegisterBackends);
        NeoForge.EVENT_BUS.addListener(this::onRegisterSaleHandlers);
        NeoForge.EVENT_BUS.addListener(this::onSalePost);
        NeoForge.EVENT_BUS.addListener(this::onShopCreated);
        NeoForge.EVENT_BUS.addListener(this::onShopRemoved);
        NeoForge.EVENT_BUS.addListener((ShopRegistryReloadedEvent event) -> sync.syncAll());
        NeoForge.EVENT_BUS.addListener(this::onShopUpdated);
        NeoForge.EVENT_BUS.addListener(this::onShopCreatePolicy);
        NeoForge.EVENT_BUS.addListener(this::onShopAccessPolicy);
        // Elements populates both registries at normal priority on this same event.
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
    }

    public ElementsCurrency currency() {
        return currency;
    }

    public ElementsCurrencyBackend backend() {
        return backend;
    }

    public ElementsSaleHandler saleHandler() {
        return saleHandler;
    }

    public ElementsShopSync sync() {
        return sync;
    }

    public ElementsConfiguration config() {
        return config;
    }

    // ---------- registration ----------

    private void onRegisterBackends(RegisterCurrencyBackendsEvent event) {
        event.register(backend);
    }

    private void onRegisterSaleHandlers(RegisterShopSaleHandlersEvent event) {
        event.register(saleHandler);
    }

    // ---------- lifecycle ----------

    private void onServerStarted(ServerStartedEvent event) {
        io.paradaux.treasury.integration.WorldGuardHook.onServerStarted(groups);
        writer.start();
        findPresentation.applyDisplayDefaults();
        sync.syncAll();
    }

    private void onServerTick(ServerTickEvent.Post event) {
        writer.dispatch();
        sync.tickStock();
    }

    MarketWriter registryWriter() {
        return writer;
    }

    public void close() {
        writer.close();
    }

    private void onShopCreated(ShopCreatedEvent event) {
        sync.syncShopById(event.shop().source(), event.shop().id());
    }

    private void onShopRemoved(ShopRemovedEvent event) {
        if (event.shop().source() == ShopSource.SERVER) {
            try {
                serverShopAccounts.clear(event.shop().id());
            } catch (RuntimeException ignored) {
                // the shop is gone; a stale mapping is harmless because lookups verify the shop
            }
        }
        sync.deactivate(event.shop());
    }

    private void onShopUpdated(ShopUpdatedEvent event) {
        if (event.change() == ShopUpdatedEvent.Change.STOCK_CHANGED) {
            sync.syncStockById(event.shop().source(), event.shop().id());
        } else {
            sync.syncShopById(event.shop().source(), event.shop().id());
        }
    }

    private void onShopCreatePolicy(ShopCreateEvent event) {
        io.paradaux.treasury.integration.WorldGuardHook.onShopCreate(event, config);
    }

    private void onShopAccessPolicy(ShopAccessEvent event) {
        io.paradaux.treasury.integration.WorldGuardHook.onShopAccess(event, config);
    }

    // ---------- sales ----------

    private void onSalePost(ShopSaleEvent.Post event) {
        ShopSale sale = event.sale();
        if (!saleHandler.handles(sale)) return;
        ShopSaleReceipt receipt = event.receipt();
        var settled = saleHandler.takeSettledOwner(sale.tradeId());
        Account acc = settled == null ? null : settled.account();
        boolean admin = sale.server() && acc == null;
        Integer accountId = null;
        String accountType = null;
        Integer firmId = null;
        UUID ownerUuid = null;
        if (settled == null) {
            // Free trades have no ledger entry. Missing metadata must not lose the sale.
            try {
                int id = sale.server() ? saleHandler.assignedServerAccountId(sale.shopId())
                        : (sale.owner() == null ? -1 : saleHandler.ownerAccountId(sale.owner()));
                admin = sale.server() && id < 0;
                if (id >= 0) acc = api.getAccountById(id);
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(ElementsBridge.class)
                        .warn("Owner unavailable for trade {}", sale.tradeId(), failure);
            }
        }
        if (acc != null) {
            accountId = acc.getAccountId();
            accountType = acc.getAccountType() == null ? null : acc.getAccountType().name();
            ownerUuid = acc.getAccountType() == AccountType.PERSONAL ? acc.getOwnerUuid() : null;
            if (acc.getAccountType() == AccountType.BUSINESS) firmId = firmIdFor(accountId);
        }
        ElementsItemMapper.Identity item = sale.item().isEmpty()
                ? new ElementsItemMapper.Identity("AIR", sale.offerKey(), sale.offerKey(), false, null)
                : ElementsItemMapper.identity(sale.item());
        String world = null;
        Integer x = null, y = null, z = null;
        if (!sale.positions().isEmpty()) {
            ShopPosition pos = sale.positions().get(0);
            world = ElementsIds.worldName(pos.dimension());
            x = pos.pos().getX();
            y = pos.pos().getY();
            z = pos.pos().getZ();
        }
        BigDecimal total = ElementsIds.amount(sale.total().amount());
        int quantity = sale.quantity();
        BigDecimal unit = quantity > 0 ? total.divide(BigDecimal.valueOf(quantity), 4, RoundingMode.HALF_UP) : total;
        BigDecimal tax = receipt.tax() == null ? BigDecimal.ZERO : ElementsIds.amount(receipt.tax().amount());
        Long txnId = parseLong(receipt.reference());
        Integer shopStock = postTradeStock(sale, receipt);
        try {
            writer.enqueue(new MarketWriter.Sale(sale.tradeId(), System.currentTimeMillis(), new ChestShopSaleRecord(
                    txnId, sale.customerBought() ? "BUY" : "SELL", sale.customer(),
                    accountId, accountType, firmId, ownerUuid, admin,
                    item.material(), item.itemKey(), item.itemName(), item.custom(), item.itemData(),
                    quantity, unit, total, tax, world, x, y, z, shopStock)));
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(ElementsBridge.class).error("Cannot queue sale {}", sale.tradeId(), failure);
        }
        // Elements fires ShopUpdatedEvent(STOCK_CHANGED) after the trade, which refreshes only
        // the stock columns for this shop.
    }

    /**
     * Stock of the traded item after the trade. Player shops always report it; server shops only
     * when their row has a finite stock limit (an unlimited server shop is like an admin shop and
     * records NULL).
     */
    private Integer postTradeStock(ShopSale sale, ShopSaleReceipt receipt) {
        if (!sale.server()) return receipt.postTradeStock();
        try {
            var eco = EconomyAPI.get();
            if (eco.isEmpty()) return null;
            var registry = eco.get().shopRegistry();
            if (registry.isEmpty()) return null;
            ShopRegistry reg = registry.get();
            var shop = reg.serverShop(sale.shopId());
            if (shop.isEmpty()) return null;
            var stock = reg.stock(shop.get());
            if (stock.isEmpty()) return null;
            StockSnapshot snapshot = stock.get();
            OfferStock os = snapshot.offer(sale.offerKey()).orElse(null);
            if (os == null || os.inShop() == Integer.MAX_VALUE) return null;
            return receipt.postTradeStock();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private Integer firmIdFor(int accountId) {
        if (shopQueryMapper == null) return null;
        try {
            return shopQueryMapper.firmIdForAccount(accountId);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static Long parseLong(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
