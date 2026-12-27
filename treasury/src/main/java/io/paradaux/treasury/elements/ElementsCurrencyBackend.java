package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.Account;
import com.tac5studios.elementsvault.Cause;
import com.tac5studios.elementsvault.Currency;
import com.tac5studios.elementsvault.Holding;
import com.tac5studios.elementsvault.Result;
import com.tac5studios.elementsvault.backend.CurrencyBackend;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.model.tax.TaxResult;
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
import java.util.Optional;

/**
 * Elements: Vault currency backend backed by Treasury's ledger.
 * Public wallets accept player UUIDs only. Shop identities resolve separately.
 * Amounts are whole cents; the ledger stores DECIMAL(19,2).
 */
public final class ElementsCurrencyBackend implements CurrencyBackend, CurrencyBackend.AsyncEscrow, CurrencyBackend.AsyncTransfers, CurrencyBackend.AsyncBalances {

    private static final Logger log = LoggerFactory.getLogger(ElementsCurrencyBackend.class);

    private final TreasuryApi api;
    private final AccountService accounts;
    private final LedgerService ledger;
    private final TaxApi tax;
    private final ElementsConfiguration config;
    private final ElementsCurrency currency;
    private volatile int systemAccountId = -1;

    public ElementsCurrencyBackend(TreasuryApi api, AccountService accounts, LedgerService ledger, TaxApi tax, ElementsConfiguration config,
                                   ElementsCurrency currency) {
        this.api = api;
        this.accounts = accounts;
        this.ledger = ledger;
        this.tax = tax;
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

    private static boolean playerId(UUID owner) {
        return owner != null && !ElementsIds.isAccountUuid(owner) && !ElementsIds.CHESTSHOP_SYSTEM_UUID.equals(owner);
    }

    int resolveAccountId(UUID owner, boolean createPersonal) {
        return playerId(owner) ? resolvePlayer(accounts, ledger, owner, createPersonal) : -1;
    }

    int resolveShopOwner(UUID owner, boolean createPersonal) {
        if (owner == null) return -1;
        if (owner.equals(ElementsIds.CHESTSHOP_SYSTEM_UUID)) return systemAccountId();
        if (ElementsIds.isAccountUuid(owner)) {
            int id = ElementsIds.accountIdFromUuid(owner);
            if (id <= 0 || !ElementsIds.toAccountUuid(id).equals(owner)) return -1;
            var target = api.getAccountById(id);
            return target != null && !target.isArchived() && (target.getAccountType() == AccountType.BUSINESS
                    || target.getAccountType() == AccountType.GOVERNMENT) ? id : -1;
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
        return resolvePersonal(accounts, ledger, owner, create);
    }

    private static int resolvePersonal(AccountService accounts, LedgerService ledger, UUID owner, boolean create) {
        if (accounts.hasGovernmentNameCollision(owner)) return -1;
        if (create) {
            var personal = ledger.resolveOrCreatePersonal(owner);
            return personal.isArchived() ? -1 : personal.getAccountId();
        }
        Integer id = accounts.findPersonalAccountId(owner);
        return id == null ? -1 : id;
    }

    // ---------- player balances ----------

    private MarketWriter worker;

    private ShopPayments payments;

    void attach(MarketWriter worker, ShopPayments payments) {
        this.payments = payments;
        this.worker = worker;
    }

    @Override
    public Optional<java.util.concurrent.CompletionStage<BigInteger>> previewBalance(UUID player) {
        if (worker == null) return Optional.empty();
        return Optional.of(worker.preview(() -> balance(player)));
    }

    @Override
    public java.util.concurrent.CompletionStage<BigInteger> balanceAsync(UUID player) {
        return worker.submitAsync(() -> balance(player));
    }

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
        if (!toOwner && !mayDebit(owner, cause)) return Result.fail(Result.Reason.NOT_SUPPORTED, currency.of(amount));
        int id = resolveAccountId(owner, true);
        if (id < 0) return Result.fail(Result.Reason.ACCOUNT_MISSING, currency.of(amount));
        int sys = systemAccountId();
        BigInteger before = ElementsIds.cents(api.getBalanceByAccountId(id));
        if (id == sys) return Result.fail(Result.Reason.NOT_SUPPORTED, currency.of(amount));
        int from = toOwner ? sys : id;
        int to = toOwner ? id : sys;
        UUID initiator = toOwner ? ElementsIds.CHESTSHOP_SYSTEM_UUID : owner;
        try {
            long txn = api.transfer(new TransferRequest(from, to, ElementsIds.amount(amount),
                    memo(cause, toOwner ? "deposit" : "withdrawal"), initiator, null, "Elements", key(UUID.randomUUID())));
            log.debug("Elements payment txn={} from={} to={}", txn, from, to);
        } catch (RuntimeException ex) {
            return fail(ex, amount);
        }
        // Only explicit external income is taxable. Refunds, player transfers,
        // auctions and shop settlement have separate accounting.
        if (toOwner && cause != null && cause.type() == Cause.Type.PLUGIN && cause.source() != null && !cause.source().isBlank()) {
            try {
                var target = api.getAccountById(id);
                if (target != null && target.getAccountType() == AccountType.PERSONAL
                        && tax.applySourceIncomeTax(owner, ElementsIds.amount(amount), cause.source()) instanceof TaxResult.Failed failure) {
                    log.warn("Income tax failed after Elements deposit to {}: {}", owner, failure);
                }
            } catch (RuntimeException failure) {
                log.warn("Income tax failed after Elements deposit to {}", owner, failure);
            }
        }
        try {
            BigInteger after = ElementsIds.cents(api.getBalanceByAccountId(id));
            return Result.ok(currency.of(amount), currency.of(before), currency.of(after));
        } catch (RuntimeException failure) {
            // A follow-up read cannot undo the posted ledger entry.
            log.warn("Balance unavailable after committed Elements payment for {}", owner, failure);
            return Result.ok(currency.of(amount), currency.of(before), null);
        }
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

    // Keep backend ownership of this namespace. Falling back to Elements' named
    // account store would create an independent balance outside Treasury.
    @Override
    public boolean hasAccount(Account account) {
        return account.isDefault() && playerId(account.owner());
    }

    @Override
    public boolean canDeposit(UUID player, BigInteger amount) {
        return playerId(player);
    }

    @Override
    public Optional<Result> transferAtomic(UUID from, UUID to, BigInteger amount, Cause cause) {
        return Optional.of(transferPlayers(from, to, amount, cause, null).result());
    }

    @Override
    public java.util.concurrent.CompletionStage<Receipt> transferAsync(UUID from, UUID to, BigInteger amount, Cause cause) {
        // Allocate before queueing so even a JDBC call still blocked at shutdown has a review key.
        byte[] key = io.paradaux.treasury.utils.Idempotency.sha256("elements:transfer:" + UUID.randomUUID());
        return worker.transfer(from, to, () -> {
            // Government wallets can also fund onboarding. Fence all redirected
            // requests, including broken redirects, and use normal routing there.
            if (amount == null || amount.signum() <= 0 || !playerId(from) || !playerId(to)
                    || !mayDebit(from, cause) || accounts.findRedirectedAccount(from).isPresent()
                    || accounts.findRedirectedAccount(to).isPresent()) {
                return MarketWriter.Payment.exclusive(() -> transferPlayers(from, to, amount, cause, key));
            }
            int sender = payments.personalWallet(from);
            int receiver = sender < 0 ? -1 : payments.personalWallet(to);
            return new MarketWriter.Payment<>(sender, receiver,
                    () -> pay(from, sender, receiver, amount, cause, key));
        }).exceptionallyCompose(error -> {
            if (error instanceof MarketWriter.OutcomeUnknown) {
                String reference = java.util.HexFormat.of().formatHex(key);
                log.error("Interrupted Elements transfer. Verify client_dedup_key {} before retrying", reference);
                error = new UnknownTransfer(reference, error);
            }
            return java.util.concurrent.CompletableFuture.failedFuture(error);
        });
    }

    private Receipt transferPlayers(UUID from, UUID to, BigInteger amount, Cause cause, byte[] key) {
        if (amount == null || amount.signum() <= 0) return new Receipt(Result.fail(Result.Reason.INVALID_AMOUNT, currency.of(0)), null);
        if (!playerId(from) || !playerId(to) || !mayDebit(from, cause)) {
            return new Receipt(Result.fail(Result.Reason.NOT_SUPPORTED, currency.of(amount)), null);
        }
        int sender = resolveAccountId(from, true);
        if (sender < 0) return new Receipt(Result.fail(Result.Reason.ACCOUNT_MISSING, currency.of(amount)), null);
        int receiver = resolveAccountId(to, true);
        return pay(from, sender, receiver, amount, cause, key);
    }

    private Receipt pay(UUID from, int sender, int receiver, BigInteger amount, Cause cause, byte[] key) {
        if (sender < 0 || receiver < 0) return new Receipt(Result.fail(Result.Reason.ACCOUNT_MISSING, currency.of(amount)), null);
        if (sender == receiver) return new Receipt(Result.fail(Result.Reason.NOT_SUPPORTED, currency.of(amount)), null);
        var request = new TransferRequest(sender, receiver, ElementsIds.amount(amount), memo(cause, "transfer"),
                from, null, "Elements", key == null ? key(UUID.randomUUID()) : key);
        try {
            if (key != null) {
                var balances = committedBalances(request);
                var after = ElementsIds.cents(balances.sender());
                return new Receipt(Result.ok(currency.of(amount), currency.of(after.add(amount)), currency.of(after)),
                        currency.of(ElementsIds.cents(balances.recipient())));
            }
            BigInteger before = ElementsIds.cents(api.getBalanceByAccountId(sender));
            api.transfer(request);
            return new Receipt(Result.ok(currency.of(amount), currency.of(before), currency.of(before.subtract(amount))), null);
        } catch (RuntimeException ex) {
            if (ex instanceof UnknownTransfer) throw ex;
            return new Receipt(fail(ex, amount), null);
        }
    }

    // The transaction interceptor commits after the balance snapshot. If the commit
    // reply was lost, confirm the unique posting on a fresh session before publishing.
    private ShopPayments.Balances committedBalances(TransferRequest request) {
        var snapshot = new java.util.concurrent.atomic.AtomicReference<ShopPayments.Balances>();
        try {
            payments.transfer(request, snapshot::set);
        } catch (RuntimeException failure) {
            if (snapshot.get() == null) throw failure;
            boolean committed;
            try {
                committed = payments.committed(request.dedupKey());
            } catch (RuntimeException lookup) {
                failure.addSuppressed(lookup);
                String key = java.util.HexFormat.of().formatHex(request.dedupKey());
                log.error("Unknown transfer outcome. Verify client_dedup_key {} before retrying", key, failure);
                throw new UnknownTransfer(key, failure);
            }
            if (!committed) throw failure;
        }
        return snapshot.get();
    }

    private static final class UnknownTransfer extends RuntimeException {
        UnknownTransfer(String key, Throwable cause) {
            super("Transfer pending review. Do not retry. Reference " + key, cause);
        }
    }

    private static boolean mayDebit(UUID from, Cause cause) {
        return cause == null || cause.type() != Cause.Type.PLAYER || from.equals(cause.actor());
    }

    // ---------- helpers ----------

    private boolean canWithdrawAccount(int accountId, BigDecimal amount) {
        io.paradaux.treasury.model.economy.Account acc = api.getAccountById(accountId);
        if (acc == null || acc.isArchived()) return false;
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

    private static byte[] key(UUID operation) {
        return io.paradaux.treasury.utils.Idempotency.sha256("elements:" + operation);
    }

    static String memo(Cause cause, String action) {
        String base = "Elements " + action;
        if (cause == null) return base;
        String text = base + " " + cause.type() + " " + java.util.Objects.toString(cause.source(), "")
                + " " + java.util.Objects.toString(cause.reason(), "");
        if (cause.actor() != null) {
            String actor = " by " + cause.actor();
            text = cause.type() == Cause.Type.AUCTION ? text + actor : base + actor + text.substring(base.length());
        }
        text = text.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip();
        int limit = TransferRequest.MAX_MESSAGE_LENGTH;
        if (text.length() <= limit) return text;
        return text.substring(0, Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit);
    }

    @Override
    public java.util.concurrent.CompletionStage<Posting> escrow(UUID operation, UUID player,
            BigInteger amount, boolean credit, Cause cause) {
        if (!playerId(player) || amount.signum() <= 0 || cause.type() != Cause.Type.AUCTION
                || !player.equals(cause.actor())) throw new IllegalArgumentException("Invalid auction payment");
        return worker.submitAsync(() -> {
            int id = resolveAccountId(player, true);
            int sys = systemAccountId();
            if (id < 0 || id == sys) return new Posting(Result.fail(Result.Reason.ACCOUNT_MISSING, currency.of(amount)), 0);
            var request = new TransferRequest(credit ? sys : id, credit ? id : sys, ElementsIds.amount(amount),
                    memo(cause, credit ? "credit" : "debit"), credit ? ElementsIds.CHESTSHOP_SYSTEM_UUID : player,
                    null, "Elements", key(operation));
            try {
                var balances = committedBalances(request);
                var after = ElementsIds.cents(credit ? balances.recipient() : balances.sender());
                var before = credit ? after.subtract(amount) : after.add(amount);
                return new Posting(Result.ok(currency.of(amount), currency.of(before), currency.of(after)), balances.transactionId());
            } catch (IllegalStateException rejected) {
                if (!"Insufficient funds".equals(rejected.getMessage())) throw rejected;
                return new Posting(fail(rejected, amount), 0);
            }
        });
    }

    private Result fail(RuntimeException ex, BigInteger amount) {
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        if (message.toLowerCase(java.util.Locale.ROOT).contains("insufficient")) {
            return Result.fail(Result.Reason.INSUFFICIENT_FUNDS, currency.of(amount), Component.literal("Not enough money"));
        }
        return Result.fail(Result.Reason.BACKEND_ERROR, currency.of(amount), Component.literal(message.isEmpty() ? "Treasury error" : message));
    }
}
