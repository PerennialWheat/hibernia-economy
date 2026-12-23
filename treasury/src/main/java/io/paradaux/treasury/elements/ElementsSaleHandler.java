package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.Money;
import com.tac5studios.elementsvault.shop.ShopSale;
import com.tac5studios.elementsvault.shop.ShopSaleHandler;
import com.tac5studios.elementsvault.shop.ShopSaleSettlement;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.internal.model.config.ElementsConfiguration;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.model.tax.TaxResult;
import io.paradaux.treasury.services.AccountService;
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
public final class ElementsSaleHandler implements ShopSaleHandler {

    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("treasury", "chestshop_ledger");
    private static final int MAX_MEMO = 250;

    private final TreasuryApi api;
    private final AccountService accounts;
    private final TaxApi taxApi;
    private final GroupResolver groups;
    private final ElementsConfiguration config;
    private final ElementsCurrency currency;
    private final ElementsCurrencyBackend backend;
    private final ServerShopAccounts serverShopAccounts;

    public ElementsSaleHandler(TreasuryApi api, AccountService accounts, TaxApi taxApi, GroupResolver groups,
                               ElementsConfiguration config, ElementsCurrency currency, ElementsCurrencyBackend backend,
                               ServerShopAccounts serverShopAccounts) {
        this.api = api;
        this.accounts = accounts;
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

    @Override
    public Money maxSpend(ShopSale sale) {
        if (sale.customerBought()) return null; // customer pays, the shop does not spend
        boolean server = sale.server();
        if (server && !serverEconomyConfigured(sale.shopId())) return null; // system account is an unlimited faucet
        int accountId = server ? serverAccountId(sale.shopId()) : ownerAccountId(sale.owner());
        if (accountId < 0) return currency.of(BigInteger.ZERO);
        Account account = api.getAccountById(accountId);
        if (account == null) return currency.of(BigInteger.ZERO);
        if (account.getAccountType() == AccountType.SYSTEM) return null;
        BigDecimal balance = api.getBalanceByAccountId(accountId);
        if (account.isAllowOverdraft()) {
            BigDecimal limit = account.getCreditLimit();
            if (limit != null && limit.signum() < 0) return null;
            if (limit != null) balance = balance.add(limit.max(BigDecimal.ZERO));
        }
        return currency.of(ElementsIds.cents(balance.max(BigDecimal.ZERO)));
    }

    @Override
    public ShopSaleSettlement settle(ShopSale sale) {
        BigInteger cents = sale.total().amount();
        if (cents == null || cents.signum() <= 0) {
            return ShopSaleSettlement.ok(currency.zero(), null); // free trade, no ledger txn
        }
        BigDecimal amount = ElementsIds.amount(cents);
        boolean server = sale.server();
        int shopAccount = server ? serverAccountId(sale.shopId()) : ownerAccountId(sale.owner());
        if (shopAccount < 0) return ShopSaleSettlement.fail(Component.literal("Shop account not found"));
        int customerAccount = backend.resolveAccountId(sale.customer(), true);
        if (customerAccount < 0) return ShopSaleSettlement.fail(Component.literal("Customer account not found"));

        boolean customerBought = sale.customerBought();
        int sender = customerBought ? customerAccount : shopAccount;
        int receiver = customerBought ? shopAccount : customerAccount;
        UUID senderInitiator = initiatorFor(sender, sale.customer());
        UUID receiverInitiator = initiatorFor(receiver, sale.customer());

        long txnId;
        try {
            if (sender == receiver) {
                txnId = 0;
            } else {
                byte[] dedup = Idempotency.sha256("chestshop:settle:" + sale.tradeId());
                txnId = api.transfer(new TransferRequest(sender, receiver, amount, memo(sale), senderInitiator,
                        null, "ChestShop", dedup));
            }
        } catch (RuntimeException ex) {
            String msg = ex.getMessage() == null ? "Payment failed" : ex.getMessage();
            return ShopSaleSettlement.fail(Component.literal(msg));
        }

        BigDecimal taxCharged = BigDecimal.ZERO;
        // An admin BUY shop (customer pays, no server economy account) is a money sink: no tax.
        // An admin SELL shop pays the customer, so the customer is the taxed seller (server rate).
        boolean receiverIsAdmin = customerBought && server && !serverEconomyConfigured(sale.shopId());
        if (txnId > 0 && !receiverIsAdmin && receiver > 0) {
            taxCharged = collectSalesTax(receiver, receiverInitiator, amount, server, sale, memo(sale));
        }
        String reference = txnId > 0 ? Long.toString(txnId) : null;
        return ShopSaleSettlement.ok(currency.of(ElementsIds.cents(taxCharged)), reference);
    }

    private BigDecimal collectSalesTax(int receiverAccount, UUID receiverInitiator, BigDecimal amount,
                                       boolean serverShop, ShopSale sale, String memo) {
        double pct = serverShop ? config.getServerTaxAmount() : config.getTaxAmount();
        if (pct <= 0) return BigDecimal.ZERO;
        if (groups.hasPermission(sale.customer(), "ChestShop.notax.buy")) return BigDecimal.ZERO;
        BigDecimal rate = BigDecimal.valueOf(pct).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
        if (rate.signum() <= 0) return BigDecimal.ZERO;
        try {
            byte[] dedup = Idempotency.sha256("chestshop:tax:" + sale.tradeId());
            String description = "ChestShop sales tax ("
                    + rate.movePointRight(2).stripTrailingZeros().toPlainString() + "% of " + amount + ") - " + memo;
            TaxResult result = taxApi.collectRateTax(receiverAccount, amount, rate, "chestshop-sales-tax",
                    description, receiverInitiator, "ChestShop", dedup);
            if (result instanceof TaxResult.Collected collected) return collected.amountCharged();
        } catch (RuntimeException ignored) {
            // tax is best effort after the primary transfer committed
        }
        return BigDecimal.ZERO;
    }

    private String memo(ShopSale sale) {
        String itemName = sale.item().isEmpty() ? sale.offerKey() : sale.item().getHoverName().getString();
        String customer = customerName(sale.customer());
        String owner = sale.server() ? "Admin Shop" : ownerName(sale.owner());
        String prefix = customer + (sale.customerBought() ? " bought x" : " sold x") + sale.quantity() + " ";
        String suffix = (sale.customerBought() ? " from " : " to ") + owner;
        int room = MAX_MEMO - prefix.length() - suffix.length();
        if (room < 1) return (prefix + suffix).substring(0, Math.min(MAX_MEMO, (prefix + suffix).length()));
        if (itemName.length() > room) itemName = itemName.substring(0, room);
        return prefix + itemName + suffix;
    }

    private static String customerName(UUID customer) {
        var player = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer() == null ? null
                : net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().getPlayerList().getPlayer(customer);
        return player != null ? player.getGameProfile().getName() : customer.toString();
    }

    private String ownerName(UUID owner) {
        if (owner == null) return "Unknown";
        int id = ownerAccountId(owner);
        if (id >= 0) {
            Account acc = api.getAccountById(id);
            if (acc != null && acc.getDisplayName() != null) return acc.getDisplayName();
        }
        return owner.toString();
    }

    /** Account id behind a shop owner UUID (personal or synthetic firm/government account). */
    public int ownerAccountId(UUID owner) {
        if (owner == null) return -1;
        if (ElementsIds.isAccountUuid(owner)) {
            int id = ElementsIds.accountIdFromUuid(owner);
            return api.hasAccountByAccountId(id) ? id : -1;
        }
        return backend.resolveAccountId(owner, true);
    }

    /** Assigned live government account id for a server shop, or -1 when none. */
    public int assignedServerAccountId(String shopId) {
        Integer id = serverShopAccounts.accountId(shopId);
        return id == null ? -1 : id;
    }

    /** True when a server shop has an assigned account or a configured server economy account that resolves. */
    public boolean serverEconomyConfigured(String shopId) {
        if (assignedServerAccountId(shopId) >= 0) return true;
        return serverEconomyConfigured();
    }

    /** True when a global server economy account is configured and resolves. */
    public boolean serverEconomyConfigured() {
        return resolveServerEconomyAccount() >= 0;
    }

    /** Account that funds/receives server shop trades: per-shop assignment, configured server account, else SYSTEM. */
    public int serverAccountId(String shopId) {
        int assigned = assignedServerAccountId(shopId);
        if (assigned >= 0) return assigned;
        return serverAccountId();
    }

    /** Global configured server economy account, else the shared SYSTEM account. */
    public int serverAccountId() {
        int configured = resolveServerEconomyAccount();
        if (configured >= 0) return configured;
        return backend.systemAccountId();
    }

    private int resolveServerEconomyAccount() {
        String configured = config.getServerEconomyAccount();
        if (configured != null && !configured.isBlank()) {
            int id = resolveServerEconomyToken(configured.trim());
            if (id >= 0) return id;
        }
        UUID fallback = parseUuid(config.getServerEconomyAccountUuid());
        if (fallback != null && !fallback.equals(new UUID(0, 0))) {
            try {
                return accounts.getOrCreatePersonalAccountId(fallback);
            } catch (RuntimeException ignored) {
                // fall back to the system account
            }
        }
        return -1;
    }

    private int resolveServerEconomyToken(String token) {
        try {
            if (token.startsWith("#")) {
                int id = Integer.parseInt(token.substring(1), 36);
                return api.hasAccountByAccountId(id) ? id : -1;
            }
            if (token.startsWith("account:")) {
                int id = Integer.parseInt(token.substring("account:".length()));
                return api.hasAccountByAccountId(id) ? id : -1;
            }
            Account gov = api.getGovernmentAccountByName(token);
            if (gov != null) return gov.getAccountId();
            UUID known = api.resolveKnownPlayerUuid(token);
            if (known != null) return accounts.getOrCreatePersonalAccountId(known);
            UUID uuid = parseUuid(token);
            if (uuid != null) return accounts.getOrCreatePersonalAccountId(uuid);
        } catch (RuntimeException ignored) {
            // fall back to the system account
        }
        return -1;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private UUID initiatorFor(int accountId, UUID customer) {
        int customerAccount = backend.resolveAccountId(customer, false);
        if (accountId == customerAccount) return customer;
        Account acc = api.getAccountById(accountId);
        if (acc != null && acc.getAccountType() == AccountType.PERSONAL && acc.getOwnerUuid() != null) {
            return acc.getOwnerUuid();
        }
        return ElementsIds.CHESTSHOP_SYSTEM_UUID;
    }
}
