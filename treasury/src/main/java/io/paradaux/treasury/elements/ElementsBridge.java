package io.paradaux.treasury.elements;

import com.google.inject.Inject;
import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.EconomyService;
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
    private final javax.sql.DataSource dataSource;
    private final ShopQueryMapper shopQueryMapper;
    private final FindPresentation findPresentation;

    @Inject
    public ElementsBridge(TreasuryApi api, AccountService accounts, LedgerService ledger, AccountRedirectCache redirects, TaxApi taxApi, GroupResolver groups,
                          MarketApi market, ShopQueryMapper shopQueryMapper,
                          ChestShopMarketMapper marketMapper, ShopPayments payments,
                          ElementsConfiguration config, EconomyConfiguration economyConfig,
                          ServerShopAccounts serverShopAccounts, FindPresentation findPresentation,
                          javax.sql.DataSource dataSource) {
        this.dataSource = dataSource;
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
        this.backend.attach(writer, payments);
        this.saleHandler = new ElementsSaleHandler(
                api, taxApi, groups, config, currency, backend, serverShopAccounts, payments, this::snapshot, this::recordReceipt, this::firmIdFor);
        writer.ownerLookup(this::resolveOwner);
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
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent event) ->
                writer.stopped());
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

    public void marketStatus(net.minecraft.server.level.ServerPlayer player) {
        if (!player.hasPermissions(4)) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Operator level 4 required."));
            return;
        }
        var pool = dataSource instanceof com.zaxxer.hikari.HikariDataSource hikari
                ? hikari.getHikariPoolMXBean() : null;
        String connections = pool == null ? "unavailable" : pool.getActiveConnections() + " active, "
                + pool.getIdleConnections() + " idle, " + pool.getThreadsAwaitingConnection() + " waiting";
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                writer.status() + "\n" + sync.listingStatus() + "\nTreasury database: " + connections));
    }

    public void reviewDelivery(net.minecraft.server.level.ServerPlayer player, String page, String trade, String expected) {
        if (!player.hasPermissions(4)) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Operator level 4 required."));
            return;
        }
        var operator = player.getUUID();
        final int number;
        final UUID id;
        try {
            number = page == null ? 1 : Integer.parseInt(page);
            id = trade == null ? null : UUID.fromString(trade);
            if (id != null && !id.toString().equalsIgnoreCase(trade)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Invalid page or trade UUID."));
            return;
        }
        writer.submit(() -> id == null ? writer.recovery().list(number)
                : writer.recovery().review(id, expected, operator), (message, error) -> {
            if (!player.hasDisconnected() && player.hasPermissions(4)) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        error == null ? message : "Delivery review failed. Check server logs."));
            }
        });
    }

    public enum RouteResult { SET, CLEARED, DENIED, FAILED, NOT_FOUND, NOT_GOVERNMENT, BLOCKED }

    public void changeRoute(net.minecraft.server.level.ServerPlayer player, String shopId, String target,
                            java.util.function.BiConsumer<RouteResult, String> reply) {
        String id = ServerShopAccounts.normalizeShopId(shopId);
        var changes = serverShopAccounts.changes();
        Object token = changes.begin(id);
        if (token == null) {
            reply.accept(RouteResult.FAILED, null);
            return;
        }
        boolean clear = target == null;
        writer.submit(() -> {
            if (!clear) return serverShopAccounts.resolve(target);
            var current = serverShopAccounts.current(id);
            return new ServerShopAccounts.Resolution(current.account(), null, current.id());
        }, (result, failure) -> {
            if (!changes.current(id, token)) return;
            boolean submitted = false;
            try {
                if (player.hasDisconnected() || writer.closing()) return;
                if (failure != null || EconomyAPI.get().flatMap(EconomyService::shopRegistry)
                        .flatMap(registry -> registry.serverShop(shopId)).isEmpty()) {
                    reply.accept(RouteResult.FAILED, null);
                    return;
                }
                if (!clear && !result.ok()) {
                    reply.accept(RouteResult.valueOf(result.error().name()), null);
                    return;
                }
                Account account = result.account();
                if (!(clear ? serverShopAccounts.canClear(player, account) : serverShopAccounts.canUse(player, account))) {
                    reply.accept(RouteResult.DENIED, null);
                    return;
                }
                changes.writing(id);
                writer.submit(() -> {
                    if (clear) return serverShopAccounts.clearIfUnchanged(id, result.expectedId());
                    serverShopAccounts.assign(id, account);
                    return true;
                }, (ok, error) -> {
                    boolean success = error == null && Boolean.TRUE.equals(ok);
                    if (!changes.finish(id, token, success)) return;
                    if (writer.closing()) return;
                    if (success) sync.syncShopById(ShopSource.SERVER, shopId);
                    if (!player.hasDisconnected()) {
                        reply.accept(!success ? RouteResult.FAILED : clear ? RouteResult.CLEARED : RouteResult.SET,
                                account == null ? null : account.getDisplayName());
                    }
                });
                submitted = true;
            } finally {
                if (!submitted) changes.finish(id, token, false);
            }
        });
    }

    private void onShopCreated(ShopCreatedEvent event) {
        sync.syncShopById(event.shop().source(), event.shop().id());
    }

    private void onShopRemoved(ShopRemovedEvent event) {
        if (event.shop().source() == ShopSource.SERVER) {
            String id = ServerShopAccounts.normalizeShopId(event.shop().id());
            var changes = serverShopAccounts.changes();
            Object token = changes.removing(id);
            writer.submit(() -> {
                serverShopAccounts.clear(id);
                return true;
            }, (ok, error) -> changes.finish(id, token, error == null));
        }
        sync.deactivate(event.shop());
    }

    private void onShopUpdated(ShopUpdatedEvent event) {
        if (event.change() == ShopUpdatedEvent.Change.STOCK_CHANGED) {
            sync.syncStock(event.shop());
        } else {
            if (event.change() == ShopUpdatedEvent.Change.ADMIN_CHANGED) sync.forgetPreviousSource(event.shop());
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
        // Our own handler calls recordReceipt even when public API events are off.
        if (!ElementsSaleHandler.ID.toString().equals(event.receipt().handlerId())) recordReceipt(event.receipt());
    }

    private ChestShopSaleRecord resolveOwner(MarketWriter.Lookup lookup, ChestShopSaleRecord base) {
        int id = lookup.serverShop() != null ? saleHandler.assignedServerAccountId(lookup.serverShop())
                : (lookup.owner() == null ? -1 : saleHandler.ownerAccountId(lookup.owner()));
        return saleHandler.withOwner(base, id < 0 ? null : api.getAccountById(id));
    }

    private void recordReceipt(ShopSaleReceipt receipt) {
        ShopSale sale = receipt.sale();
        var paid = saleHandler.takePayment(sale.tradeId());
        var base = paid == null ? snapshot(sale) : paid.sale();
        var lookup = paid == null ? new MarketWriter.Lookup(sale.owner(), sale.server() ? sale.shopId() : null) : null;
        BigDecimal tax = paid != null ? paid.tax()
                : receipt.tax() == null ? BigDecimal.ZERO : ElementsIds.amount(receipt.tax().amount());
        Long txnId = paid == null ? parseLong(receipt.reference()) : Long.valueOf(paid.transaction());
        var completed = new ChestShopSaleRecord(txnId, base.direction(), base.customerUuid(), base.shopAccountId(),
                base.shopAccountType(), base.shopFirmId(), base.shopOwnerUuid(), base.adminShop(),
                base.material(), base.itemKey(), base.itemName(), base.itemCustom(), base.itemData(),
                base.quantity(), base.unitPrice(), base.totalPrice(), tax, base.world(), base.signX(), base.signY(),
                base.signZ(), postTradeStock(sale, receipt));
        try {
            writer.record(new MarketWriter.Sale(sale.tradeId(), System.currentTimeMillis(), completed, paid != null, lookup));
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(ElementsBridge.class).error("Cannot queue sale {}", sale.tradeId(), failure);
        }
        // Elements fires ShopUpdatedEvent(STOCK_CHANGED) after the trade, which refreshes only
        // the stock columns for this shop.
    }

    private ChestShopSaleRecord snapshot(ShopSale sale) {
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
        return new ChestShopSaleRecord(
                    null, sale.customerBought() ? "BUY" : "SELL", sale.customer(),
                    null, null, null, null, sale.server(),
                    item.material(), item.itemKey(), item.itemName(), item.custom(), item.itemData(),
                    quantity, unit, total, BigDecimal.ZERO, world, x, y, z, null);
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
