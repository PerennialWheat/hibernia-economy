package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.Money;
import com.tac5studios.elementsvault.shop.ShopSale;
import com.tac5studios.elementsvault.shop.ShopSaleHandler;
import com.tac5studios.elementsvault.shop.ShopSaleSettlement;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.api.market.ChestShopSaleRecord;
import java.util.function.BiFunction;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.internal.model.config.ElementsConfiguration;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.model.tax.TaxResult;
import io.paradaux.treasury.services.GroupResolver;
import io.paradaux.treasury.utils.Idempotency;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Settles Elements shop trades through the Treasury ledger: a direct transfer from buyer to
 * seller, then sales tax from the seller, matching the old ChestShop settlement.
 */
@lombok.extern.slf4j.Slf4j
public final class ElementsSaleHandler implements ShopSaleHandler {

    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("treasury", "chestshop_ledger");
    private static final int MAX_MEMO = 250;

    private final TreasuryApi api;
    private final TaxApi taxApi;
    private final GroupResolver groups;
    private final ElementsConfiguration config;
    private final ElementsCurrency currency;
    private final ElementsCurrencyBackend backend;
    private final ServerShopAccounts serverShopAccounts;

    private final ShopPayments payments;
    private final BiFunction<ShopSale, Account, ChestShopSaleRecord> snapshot;

    public ElementsSaleHandler(TreasuryApi api, TaxApi taxApi, GroupResolver groups,
                               ElementsConfiguration config, ElementsCurrency currency, ElementsCurrencyBackend backend,
                               ServerShopAccounts serverShopAccounts, ShopPayments payments,
                               BiFunction<ShopSale, Account, ChestShopSaleRecord> snapshot) {
        this.payments = payments;
        this.snapshot = snapshot;
        this.api = api;
        this.taxApi = taxApi;
        this.groups = groups;
        this.config = config;
        this.currency = currency;
        this.backend = backend;
        this.serverShopAccounts = serverShopAccounts;
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    static boolean treasuryPrice(Money price) {
        return price != null && ElementsCurrency.ID.equals(price.currency().id());
    }

    @Override
    public boolean handles(ShopSale sale) {
        return handlesPrices(sale.bundlePrice(), sale.total());
    }

    static boolean handlesPrices(Money bundle, Money total) {
        return treasuryPrice(bundle) && treasuryPrice(total);
    }

    static boolean validPrices(Money bundle, Money total) {
        return handlesPrices(bundle, total) && bundle.amount().signum() >= 0 && total.amount().signum() >= 0;
    }

    // Only ShopDisplays sends this sentinel. Interactive quotes and trades must always read live.
    private static final UUID ZERO_UUID = new UUID(0L, 0L);
    private final java.util.Map<Object, Money> displayLimits = new java.util.HashMap<>();
    private final java.util.Set<Object> pending = new java.util.HashSet<>();
    private final java.util.Set<Object> visible = new java.util.HashSet<>();
    private int displayTick = -1;
    private MarketWriter displayWorker;

    void displayWorker(MarketWriter writer) {
        displayWorker = writer;
    }

    @Override
    public java.util.Optional<java.util.concurrent.CompletionStage<Money>> previewMaxSpend(ShopSale sale) {
        if (displayWorker == null || sale.customerBought()) return java.util.Optional.empty();
        String serverShop = sale.server() ? sale.shopId() : null;
        UUID owner = sale.owner();
        if (serverShop != null && serverShopAccounts.changes().blocked(serverShop)) {
            return java.util.Optional.of(java.util.concurrent.CompletableFuture.completedFuture(currency.zero()));
        }
        return java.util.Optional.of(displayWorker.preview(() -> spendingLimit(serverShop, owner)));
    }

    @Override
    public Money maxSpend(ShopSale sale) {
        if (sale.customerBought()) return null;
        String serverShop = sale.server() ? sale.shopId() : null;
        UUID owner = sale.owner();
        if (serverShop != null && serverShopAccounts.changes().blocked(serverShop)) return currency.zero();
        if (displayWorker != null && ZERO_UUID.equals(sale.customer())) {
            var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            if (server != null && server.isSameThread()) {
                int tick = server.getTickCount();
                if (displayTick != tick) {
                    if (displayTick < 0 || tick - displayTick > 40) displayLimits.clear();
                    else displayLimits.keySet().retainAll(visible);
                    visible.clear();
                    displayTick = tick;
                }
                Object key = serverShop == null ? owner : serverShop;
                if (visible.add(key) && pending.add(key)) {
                    displayWorker.submit(() -> spendingLimit(serverShop, owner), (value, failure) -> {
                        pending.remove(key);
                        if (failure == null) displayLimits.put(key, value);
                        else displayLimits.remove(key);
                    });
                }
                // Null means unlimited, so an unknown balance must be displayed conservatively.
                return displayLimits.getOrDefault(key, currency.zero());
            }
        }
        return spendingLimit(serverShop, owner);
    }

    private Money spendingLimit(String serverShop, UUID owner) {
        if (serverShop != null) return serverSpendingLimit(serverShop);
        int accountId = ownerAccountId(owner);
        if (accountId < 0) return currency.of(BigInteger.ZERO);
        Account account = api.getAccountById(accountId);
        return spendable(account);
    }

    Money serverSpendingLimit(String shopId) {
        Integer assigned = serverShopAccounts.rawAccountId(shopId);
        if (assigned != null) {
            Account account = api.getAccountById(assigned);
            return isUsableGovernmentAccount(account) ? spendable(account) : currency.of(BigInteger.ZERO);
        }
        if (!serverEconomyConfigured()) return null;
        int configured = resolveServerEconomyAccount(false);
        if (configured < 0) return currency.zero();
        Account account = api.getAccountById(configured);
        return spendable(account);
    }

    private boolean canTrade(Account account) {
        return account != null && !account.isArchived()
                && (account.getAccountType() != AccountType.GOVERNMENT || !config.isGovernmentShopBlocked(account.getDisplayName()));
    }

    private Money spendable(Account account) {
        if (!canTrade(account)) return currency.zero();
        if (account.getAccountType() == AccountType.SYSTEM) return null;
        int accountId = account.getAccountId();
        BigDecimal balance = api.getBalanceByAccountId(accountId);
        if (account.isAllowOverdraft()) {
            BigDecimal limit = account.getCreditLimit();
            if (limit != null && limit.signum() < 0) return null;
            if (limit != null) balance = balance.add(limit.max(BigDecimal.ZERO));
        }
        return currency.of(ElementsIds.cents(balance.max(BigDecimal.ZERO)));
    }

    private boolean isUsableGovernmentAccount(Account account) {
        return account != null
                && account.getAccountType() == AccountType.GOVERNMENT
                && !account.isArchived()
                && !config.isGovernmentShopBlocked(account.getDisplayName());
    }

    @Override
    public ShopSaleSettlement settle(ShopSale sale) {
        BigInteger cents = sale.total().amount();
        if (!validPrices(sale.bundlePrice(), sale.total())) {
            return ShopSaleSettlement.fail(Component.literal("Invalid Treasury shop price."));
        }
        if (cents.signum() == 0) {
            return ShopSaleSettlement.ok(currency.zero(), null); // free trade, no ledger txn
        }
        BigDecimal amount = ElementsIds.amount(cents);
        boolean server = sale.server();
        boolean assignedGovernmentShop = false;
        Account account;
        int shopAccount;
        if (server) {
            Integer assigned;
            try {
                if (serverShopAccounts.changes().blocked(sale.shopId())) {
                    return ShopSaleSettlement.fail(Component.literal("Shop account unavailable."));
                }
                assigned = serverShopAccounts.rawAccountId(sale.shopId());
            } catch (RuntimeException failure) {
                log.warn("Cannot determine account for shop {}", sale.shopId(), failure);
                return ShopSaleSettlement.fail(Component.literal("Shop account unavailable."));
            }
            if (assigned != null) {
                assignedGovernmentShop = true;
                account = api.getAccountById(assigned);
                if (account == null || account.getAccountType() != AccountType.GOVERNMENT) {
                    return ShopSaleSettlement.fail(Component.literal("Economy account from shop owner doesn't exist!"));
                }
                if (account.isArchived() || config.isGovernmentShopBlocked(account.getDisplayName())) {
                    return ShopSaleSettlement.fail(Component.literal("This shop's account has been closed, so it can't trade."));
                }
                shopAccount = assigned;
            } else {
                shopAccount = serverAccountId();
                account = shopAccount >= 0 ? api.getAccountById(shopAccount) : null;
                if (shopAccount < 0 || account == null) {
                    return ShopSaleSettlement.fail(Component.literal("Economy account from shop owner doesn't exist!"));
                }
                if (!canTrade(account)) {
                    return ShopSaleSettlement.fail(Component.literal("This shop's account has been closed, so it can't trade."));
                }
            }
        } else {
            shopAccount = backend.resolveShopOwner(sale.owner(), true);
            if (shopAccount < 0) {
                return ShopSaleSettlement.fail(Component.literal("Economy account from shop owner doesn't exist!"));
            }
            account = api.getAccountById(shopAccount);
            if (account == null) {
                return ShopSaleSettlement.fail(Component.literal("Economy account from shop owner doesn't exist!"));
            }
            if (!canTrade(account)) {
                return ShopSaleSettlement.fail(Component.literal("This shop's account has been closed, so it can't trade."));
            }
        }
        int customerAccount = backend.resolveAccountId(sale.customer(), true);
        if (customerAccount < 0) return ShopSaleSettlement.fail(Component.literal("Customer account not found"));

        boolean customerBought = sale.customerBought();
        int sender = customerBought ? customerAccount : shopAccount;
        int receiver = customerBought ? shopAccount : customerAccount;
        if (sender == receiver) {
            return ShopSaleSettlement.fail(Component.literal("Both sides of this trade use the same account."));
        }
        UUID senderInitiator = initiatorFor(sender, customerAccount, sale.customer(), account);
        UUID receiverInitiator = initiatorFor(receiver, customerAccount, sale.customer(), account);

        String description = memo(sale, account, assignedGovernmentShop);
        boolean receiverIsAdmin = customerBought && server && !assignedGovernmentShop && !serverEconomyConfigured();
        long txnId;
        ChestShopSaleRecord record;
        try {
            byte[] dedup = Idempotency.sha256("chestshop:settle:" + sale.tradeId());
            record = snapshot.apply(sale, server && !assignedGovernmentShop ? null : account);
            txnId = payments.pay(sale.tradeId(), new TransferRequest(sender, receiver, amount, description,
                    senderInitiator, null, "ChestShop", dedup), record);
        } catch (RuntimeException ex) {
            log.warn("Shop payment failed for trade {}", sale.tradeId(), ex);
            return ShopSaleSettlement.fail(Component.literal("Payment failed."));
        }

        BigDecimal taxCharged = BigDecimal.ZERO;
        // An admin BUY shop (customer pays, no server economy account) is a money sink: no tax.
        // An admin SELL shop pays the customer, so the customer is the taxed seller (server rate).
        if (txnId > 0 && !receiverIsAdmin && receiver > 0) {
            // A post-commit failure must never make Elements reverse the inventory transfer.
            try {
                taxCharged = collectSalesTax(receiver, receiverInitiator, amount, server, assignedGovernmentShop, sale, description);
            } catch (RuntimeException failure) {
                log.warn("Sales tax failed after committed shop transaction {}", txnId, failure);
            }
        }
        // The post event runs synchronously. Keep the resolved owner even if the DB goes
        // offline immediately after commit. An interrupted event must not retain a trade.
        receipts.put(sale.tradeId(), new Payment(txnId, record));
        return ShopSaleSettlement.ok(currency.of(ElementsIds.cents(taxCharged)), Long.toString(txnId));
    }

    record Payment(long transaction, ChestShopSaleRecord sale) {}

    private final java.util.Map<UUID, Payment> receipts = new java.util.WeakHashMap<>();

    Payment takePayment(UUID tradeId) {
        return receipts.remove(tradeId);
    }

    private BigDecimal collectSalesTax(int receiverAccount, UUID receiverInitiator, BigDecimal amount,
                                       boolean serverShop, boolean assignedGovernmentShop,
                                       ShopSale sale, String memo) {
        // A per-shop government account behaves like a G: sign shop (normal tax rate); the shared
        // server-economy/SYSTEM admin shop uses the server tax rate.
        double pct = (serverShop && !assignedGovernmentShop) ? config.getServerTaxAmount() : config.getTaxAmount();
        if (pct <= 0 || receiverAccount == taxApi.getDefaultTaxAccountId()) return BigDecimal.ZERO;
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        var customer = server == null ? null : server.getPlayerList().getPlayer(sale.customer());
        boolean operator = customer != null && server.getPlayerList().isOp(customer.getGameProfile());
        if (groups.hasPermission(sale.customer(), "ChestShop.notax.buy", operator)) return BigDecimal.ZERO;
        BigDecimal rate = BigDecimal.valueOf(pct).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
        if (rate.signum() <= 0) return BigDecimal.ZERO;
        byte[] dedup = Idempotency.sha256("chestshop:tax:" + sale.tradeId());
        String description = "ChestShop sales tax ("
                + rate.movePointRight(2).stripTrailingZeros().toPlainString() + "% of " + amount + ") \u2014 " + memo;
        TaxResult result = taxApi.collectRateTax(receiverAccount, amount, rate, "chestshop-sales-tax",
                description, receiverInitiator, "ChestShop", dedup);
        if (result instanceof TaxResult.Collected collected) return collected.amountCharged();
        return BigDecimal.ZERO;
    }

    private String memo(ShopSale sale, Account account, boolean assignedGovernmentShop) {
        String itemName = sale.item().isEmpty() ? sale.offerKey() : sale.item().getHoverName().getString();
        String customer = customerName(sale.customer());
        String owner = ownerLabel(sale.server(), assignedGovernmentShop, sale.owner(), account.getDisplayName());
        String prefix = customer + (sale.customerBought() ? " bought x" : " sold x") + sale.quantity() + " ";
        String suffix = (sale.customerBought() ? " from " : " to ") + owner;
        int room = MAX_MEMO - prefix.length() - suffix.length();
        if (room < 1) return (prefix + suffix).substring(0, Math.min(MAX_MEMO, (prefix + suffix).length()));
        if (itemName.length() > room) itemName = itemName.substring(0, room);
        return prefix + itemName + suffix;
    }

    // Reuse the validated settlement account. A second resolution can race a redirect change.
    static String ownerLabel(boolean server, boolean assigned, UUID owner, String displayName) {
        if (server) return assigned && displayName != null && !displayName.isBlank() ? displayName : "Admin Shop";
        if (owner == null) return "Unknown";
        return displayName == null ? owner.toString() : displayName;
    }

    private static String customerName(UUID customer) {
        var player = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer() == null ? null
                : net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().getPlayerList().getPlayer(customer);
        return player != null ? player.getGameProfile().getName() : customer.toString();
    }

    /** Account id behind a shop owner UUID (personal or synthetic firm/government account). */
    public int ownerAccountId(UUID owner) {
        return backend.resolveShopOwner(owner, false);
    }

    /**
     * Account id assigned to a server shop (raw mapping, even if the account later became invalid),
     * or -1 when none. Invalid assignments must fail closed instead of falling back to SYSTEM.
     */
    public int assignedServerAccountId(String shopId) {
        Integer id = serverShopAccounts.rawAccountId(shopId);
        return id == null ? -1 : id;
    }

    /** True when a server shop has an assigned account or a configured server economy account. */
    public boolean serverEconomyConfigured(String shopId) {
        if (assignedServerAccountId(shopId) >= 0) return true;
        return serverEconomyConfigured();
    }

    /** An invalid configured account must never turn into an unlimited SYSTEM shop. */
    public boolean serverEconomyConfigured() {
        String token = config.getServerEconomyAccount();
        String fallback = config.getServerEconomyAccountUuid();
        return (token != null && !token.isBlank()) || (fallback != null && !fallback.isBlank()
                && !ZERO_UUID.toString().equals(fallback.trim()));
    }

    /** Account that funds/receives server shop trades: per-shop assignment, configured server account, else SYSTEM. */
    public int serverAccountId(String shopId) {
        int assigned = assignedServerAccountId(shopId);
        if (assigned >= 0) return assigned;
        return serverAccountId();
    }

    /** Global configured server economy account, else the shared SYSTEM account. */
    public int serverAccountId() {
        return serverEconomyConfigured() ? resolveServerEconomyAccount(true) : backend.systemAccountId();
    }

    private int resolveServerEconomyAccount(boolean create) {
        String configured = config.getServerEconomyAccount();
        if (configured != null && !configured.isBlank()) {
            String token = configured.trim();
            try {
                if (token.startsWith("#")) return Integer.parseInt(token.substring(1), 36);
                if (token.startsWith("account:")) return Integer.parseInt(token.substring("account:".length()));
            } catch (NumberFormatException invalid) {
                return -1;
            }
            Account gov = api.getGovernmentAccountByName(token);
            if (gov != null) return gov.isArchived() ? -1 : gov.getAccountId();
            UUID known = parseUuid(token);
            if (known == null) known = api.resolveKnownPlayerUuid(token);
            if (known != null) return backend.resolveAccountId(known, create);
        }
        UUID fallback = parseUuid(config.getServerEconomyAccountUuid());
        return fallback == null || ZERO_UUID.equals(fallback) ? -1 : backend.resolveAccountId(fallback, create);
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static UUID initiatorFor(int accountId, int customerAccount, UUID customer, Account acc) {
        if (accountId == customerAccount) return customer;
        if (acc.getAccountType() == AccountType.PERSONAL && acc.getOwnerUuid() != null) {
            return acc.getOwnerUuid();
        }
        return ElementsIds.CHESTSHOP_SYSTEM_UUID;
    }
}
