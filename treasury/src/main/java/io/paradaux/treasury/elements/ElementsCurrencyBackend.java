package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.Account;
import com.tac5studios.elementsvault.Cause;
import com.tac5studios.elementsvault.Currency;
import com.tac5studios.elementsvault.Holding;
import com.tac5studios.elementsvault.Result;
import com.tac5studios.elementsvault.backend.CurrencyBackend;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.internal.model.config.ElementsConfiguration;
import io.paradaux.treasury.model.Page;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.model.economy.BalanceEntry;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Elements: Vault currency backend backed by Treasury's ledger.
 * Player and synthetic account UUIDs (firms, government, system) map to Treasury accounts.
 * Amounts are whole cents; the ledger stores DECIMAL(19,2).
 */
public final class ElementsCurrencyBackend implements CurrencyBackend {

    private static final Logger log = LoggerFactory.getLogger(ElementsCurrencyBackend.class);

    private final TreasuryApi api;
    private final AccountService accounts;
    private final LedgerService ledger;
    private final ElementsConfiguration config;
    private final ElementsCurrency currency;
    private volatile int systemAccountId = -1;

    public ElementsCurrencyBackend(TreasuryApi api, AccountService accounts, LedgerService ledger, ElementsConfiguration config,
                                   ElementsCurrency currency) {
        this.api = api;
        this.accounts = accounts;
        this.ledger = ledger;
        this.config = config;
        this.currency = currency;
    }

    @Override
    public ResourceLocation id() {
        return ElementsCurrency.ID;
    }

    @Override
    public Currency currency() {
        return currency;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    public int systemAccountId() {
        int id = systemAccountId;
        if (id < 0) {
            synchronized (this) {
                if (systemAccountId < 0) {
                    systemAccountId = resolveSystemAccountId();
                }
                id = systemAccountId;
            }
        }
        return id;
    }

    /**
     * Main ChestShop finds its SYSTEM account by type + owner UUID, so its display name is only a
     * label. Look up by that stable identity first, then reuse a plugin-keyed account, and only
     * create one when neither exists.
     */
    private int resolveSystemAccountId() {
        String configured = config.getSystemAccountName();
        final String displayName = configured == null || configured.isBlank() ? "ChestShop System" : configured;
        try {
            List<io.paradaux.treasury.model.economy.Account> existing =
                    api.getAccountsByTypeAndOwner(AccountType.SYSTEM, ElementsIds.CHESTSHOP_SYSTEM_UUID);
            if (existing != null && !existing.isEmpty()) {
                io.paradaux.treasury.model.economy.Account account = existing.stream()
                        .filter(a -> displayName.equals(a.getDisplayName()))
                        .findFirst()
                        .orElse(existing.get(0));
                if (!displayName.equals(account.getDisplayName())) {
                    try {
                        accounts.updateAccount(account.withDisplayName(displayName));
                    } catch (RuntimeException ex) {
                        log.warn("Could not rename SYSTEM account {} to '{}': {}",
                                account.getAccountId(), displayName, ex.toString());
                    }
                }
                return account.getAccountId();
            }
        } catch (RuntimeException ex) {
            log.warn("Could not look up the ChestShop SYSTEM account by owner: {}", ex.toString());
        }
        return accounts.getOrCreateSystemAccountId(displayName, ElementsIds.CHESTSHOP_SYSTEM_UUID);
    }

    /** Resolves a player or synthetic UUID to a Treasury account id, or -1 when unknown. */
    public int resolveAccountId(UUID owner, boolean createPersonal) {
        if (owner == null) return -1;
        if (owner.equals(ElementsIds.CHESTSHOP_SYSTEM_UUID)) return systemAccountId();
        if (ElementsIds.isAccountUuid(owner)) {
            int id = ElementsIds.accountIdFromUuid(owner);
            return api.hasAccountByAccountId(id) ? id : -1;
        }
        return resolvePlayer(accounts, ledger, owner, createPersonal);
    }

    // Only default external wallets follow redirects. A broken redirect must never
    // silently debit a personal wallet or create one with a starting balance.
    static int resolvePlayer(AccountService accounts, LedgerService ledger, UUID owner, boolean create) {
        Integer redirect = accounts.findRedirectedAccount(owner).orElse(null);
        if (redirect != null) {
            var target = accounts.getAccountById(redirect);
            return target != null && !target.isArchived() && target.getAccountType() == AccountType.GOVERNMENT
                    ? redirect : -1;
        }
        if (accounts.hasGovernmentNameCollision(owner)) return -1;
        if (create) {
            var personal = ledger.resolveOrCreatePersonal(owner);
            return personal.isArchived() ? -1 : personal.getAccountId();
        }
        Integer id = accounts.findPersonalAccountId(owner);
        return id == null ? -1 : id;
    }

    // ---------- player balances ----------

    @Override
    public BigInteger balance(UUID player) {
        int id = resolveAccountId(player, false);
        if (id < 0) return BigInteger.ZERO;
        return ElementsIds.cents(api.getBalanceByAccountId(id));
    }

    @Override
    public Result withdraw(UUID player, BigInteger amount, Cause cause) {
        if (amount == null || amount.signum() <= 0) return Result.fail(Result.Reason.INVALID_AMOUNT, currency.of(amount == null ? BigInteger.ZERO : amount));
        return move(player, amount, false, cause);
    }

    @Override
    public Result deposit(UUID player, BigInteger amount, Cause cause) {
        if (amount == null || amount.signum() <= 0) return Result.fail(Result.Reason.INVALID_AMOUNT, currency.of(amount == null ? BigInteger.ZERO : amount));
        return move(player, amount, true, cause);
    }

    private Result move(UUID owner, BigInteger amount, boolean toOwner, Cause cause) {
        int id = resolveAccountId(owner, true);
        if (id < 0) return Result.fail(Result.Reason.ACCOUNT_MISSING, currency.of(amount));
        int sys = systemAccountId();
        BigInteger before = ElementsIds.cents(api.getBalanceByAccountId(id));
        if (id == sys) {
            return Result.ok(currency.of(amount), currency.of(before), currency.of(before));
        }
        int from = toOwner ? sys : id;
        int to = toOwner ? id : sys;
        UUID initiator = initiatorForAccount(from, owner);
        try {
            api.transfer(new TransferRequest(from, to, ElementsIds.amount(amount), memo(cause, toOwner),
                    initiator, null, "Elements", null));
        } catch (RuntimeException ex) {
            return fail(ex, amount);
        }
        BigInteger after = ElementsIds.cents(api.getBalanceByAccountId(id));
        return Result.ok(currency.of(amount), currency.of(before), currency.of(after));
    }

    @Override
    public boolean canWithdraw(UUID player, BigInteger amount) {
        int id = resolveAccountId(player, false);
        return id >= 0 && canWithdrawAccount(id, ElementsIds.amount(amount));
    }

    @Override
    public List<Holding> top(int limit) {
        Page<BalanceEntry> page = api.getTopBalances(0, Math.max(1, limit));
        List<Holding> out = new ArrayList<>();
        for (BalanceEntry entry : page.items()) {
            UUID owner = entry.getOwnerUuid() != null ? entry.getOwnerUuid() : ElementsIds.toAccountUuid(entry.getAccountId());
            out.add(new Holding(owner, currency.of(ElementsIds.cents(entry.getBalance()))));
        }
        return out;
    }

    // ---------- accounts ----------

    @Override
    public boolean supportsAccounts() {
        return true;
    }

    private int accountId(Account account, boolean createPersonal) {
        if (account.isDefault()) return resolveAccountId(account.owner(), createPersonal);
        String name = account.name() == null ? "" : account.name().trim();
        try {
            if (name.startsWith("#")) {
                int id = Integer.parseInt(name.substring(1), 36);
                return api.hasAccountByAccountId(id) ? id : -1;
            }
            if (name.startsWith("account:")) {
                int id = Integer.parseInt(name.substring("account:".length()));
                return api.hasAccountByAccountId(id) ? id : -1;
            }
        } catch (NumberFormatException ignored) {
            // not an account id
        }
        return -1;
    }

    @Override
    public boolean hasAccount(Account account) {
        if (account.isDefault()) {
            UUID owner = account.owner();
            if (owner != null && !ElementsIds.isAccountUuid(owner) && !owner.equals(ElementsIds.CHESTSHOP_SYSTEM_UUID)) return true;
        }
        return accountId(account, false) >= 0;
    }

    @Override
    public BigInteger balance(Account account) {
        int id = accountId(account, false);
        if (id < 0) return BigInteger.ZERO;
        return ElementsIds.cents(api.getBalanceByAccountId(id));
    }

    @Override
    public boolean canWithdraw(Account account, BigInteger amount) {
        int id = accountId(account, false);
        return id >= 0 && canWithdrawAccount(id, ElementsIds.amount(amount));
    }

    @Override
    public Result withdraw(Account account, BigInteger amount, Cause cause) {
        if (amount == null || amount.signum() <= 0) return Result.fail(Result.Reason.INVALID_AMOUNT, currency.of(BigInteger.ZERO));
        int id = accountId(account, account.isDefault());
        if (id < 0) return Result.fail(Result.Reason.ACCOUNT_MISSING, currency.of(amount));
        int sys = systemAccountId();
        BigInteger before = ElementsIds.cents(api.getBalanceByAccountId(id));
        if (id == sys) return Result.ok(currency.of(amount), currency.of(before), currency.of(before));
        try {
            api.transfer(new TransferRequest(id, sys, ElementsIds.amount(amount), memo(cause, false),
                    initiatorForAccount(id, account.owner()), null, "Elements", null));
        } catch (RuntimeException ex) {
            return fail(ex, amount);
        }
        BigInteger after = ElementsIds.cents(api.getBalanceByAccountId(id));
        return Result.ok(currency.of(amount), currency.of(before), currency.of(after));
    }

    @Override
    public Result deposit(Account account, BigInteger amount, Cause cause) {
        if (amount == null || amount.signum() <= 0) return Result.fail(Result.Reason.INVALID_AMOUNT, currency.of(BigInteger.ZERO));
        int id = accountId(account, account.isDefault());
        if (id < 0) return Result.fail(Result.Reason.ACCOUNT_MISSING, currency.of(amount));
        int sys = systemAccountId();
        BigInteger before = ElementsIds.cents(api.getBalanceByAccountId(id));
        if (id == sys) return Result.ok(currency.of(amount), currency.of(before), currency.of(before));
        try {
            api.transfer(new TransferRequest(sys, id, ElementsIds.amount(amount), memo(cause, true),
                    initiatorForAccount(sys, account.owner()), null, "Elements", null));
        } catch (RuntimeException ex) {
            return fail(ex, amount);
        }
        BigInteger after = ElementsIds.cents(api.getBalanceByAccountId(id));
        return Result.ok(currency.of(amount), currency.of(before), currency.of(after));
    }

    @Override
    public boolean canDeposit(Account account, BigInteger amount) {
        return hasAccount(account);
    }

    @Override
    public List<Account> accounts(UUID owner) {
        List<Account> out = new ArrayList<>();
        for (io.paradaux.treasury.model.economy.Account acc : api.getAccountsByOwner(owner)) {
            if (acc.getAccountType() == AccountType.PERSONAL) continue;
            out.add(new Account(owner, "#" + Integer.toString(acc.getAccountId(), 36), currency));
        }
        return out;
    }

    // ---------- helpers ----------

    private boolean canWithdrawAccount(int accountId, BigDecimal amount) {
        io.paradaux.treasury.model.economy.Account acc = api.getAccountById(accountId);
        if (acc == null) return false;
        BigDecimal balance = api.getBalanceByAccountId(accountId);
        if (acc.getAccountType() == AccountType.SYSTEM) return true;
        if (acc.isAllowOverdraft()) {
            BigDecimal limit = acc.getCreditLimit();
            if (limit != null && limit.signum() < 0) return true;
            BigDecimal room = limit == null ? BigDecimal.ZERO : limit.max(BigDecimal.ZERO);
            return balance.add(room).compareTo(amount) >= 0;
        }
        return balance.compareTo(amount) >= 0;
    }

    /** Personal accounts act for themselves; system and synthetic accounts act as the system account. */
    private UUID initiatorForAccount(int accountId, UUID fallbackOwner) {
        if (accountId == systemAccountId()) return ElementsIds.CHESTSHOP_SYSTEM_UUID;
        io.paradaux.treasury.model.economy.Account acc = api.getAccountById(accountId);
        if (acc != null && acc.getAccountType() == AccountType.PERSONAL && acc.getOwnerUuid() != null) {
            return acc.getOwnerUuid();
        }
        return ElementsIds.CHESTSHOP_SYSTEM_UUID;
    }

    private static String memo(Cause cause, boolean deposit) {
        String base = deposit ? "Elements deposit" : "Elements withdrawal";
        if (cause != null && cause.reason() != null && !cause.reason().isBlank()) return base + ": " + cause.reason();
        return base;
    }

    private Result fail(RuntimeException ex, BigInteger amount) {
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        if (message.toLowerCase().contains("insufficient")) {
            return Result.fail(Result.Reason.INSUFFICIENT_FUNDS, currency.of(amount), Component.literal("Not enough money"));
        }
        return Result.fail(Result.Reason.BACKEND_ERROR, currency.of(amount), Component.literal(message.isEmpty() ? "Treasury error" : message));
    }
}
