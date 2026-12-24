package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.api.CurrencyFormatter;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.economy.EconomyProvider;
import io.github.md5sha256.realty.economy.HoldingAccount;
import io.github.md5sha256.realty.economy.PartyWallets;
import io.github.md5sha256.realty.economy.PaymentResult;
import io.github.md5sha256.realty.economy.TreasuryEconomyProvider;
import io.github.md5sha256.realty.economy.TreasuryHoldingAccount;
import io.paradaux.treasury.api.TreasuryApi;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Economy plumbing for the NeoForge layer: wraps the copied Treasury-backed
 * {@link EconomyProvider}, Realty's holding account and the due payout/refund settlement.
 * Treasury is resolved lazily so Realty can still start (and retry later) if Treasury's API is not
 * ready at construction time.
 */
public final class EconomyService {

    private final RealtyBackend backend;
    private final Logger logger;
    private final boolean holdingEnabled;
    private volatile @Nullable TreasuryApi treasury;
    private volatile @Nullable EconomyProvider economy;
    private volatile @Nullable PartyWallets wallets;
    private volatile HoldingAccount holding = HoldingAccount.none("Treasury is not available");

    public EconomyService(@NotNull RealtyBackend backend, boolean holdingEnabled, @NotNull Logger logger) {
        this.backend = backend;
        this.logger = logger;
        this.holdingEnabled = holdingEnabled;
        tryInitialize();
    }

    private synchronized void tryInitialize() {
        if (economy != null) {
            return;
        }
        TreasuryApi api = TreasuryBridge.api();
        if (api == null) {
            return;
        }
        this.treasury = api;
        this.wallets = new PartyWallets(api);
        this.economy = new TreasuryEconomyProvider(api, this.wallets);
        if (holdingEnabled) {
            HoldingAccount account;
            try {
                account = TreasuryHoldingAccount.create(api, logger);
            } catch (Throwable failure) {
                logger.log(Level.WARNING, "Could not set up Realty's Treasury holding account: "
                        + failure.getMessage());
                account = HoldingAccount.none("the holding account could not be set up: " + failure.getMessage());
            }
            this.holding = account;
        } else {
            this.holding = HoldingAccount.none("the holding account is disabled in config/realty/config.yml");
        }
    }

    public boolean available() {
        if (economy == null) {
            tryInitialize();
        }
        return economy != null;
    }

    public @Nullable TreasuryApi treasury() {
        if (economy == null) {
            tryInitialize();
        }
        return treasury;
    }

    public @NotNull HoldingAccount holding() {
        if (economy == null) {
            tryInitialize();
        }
        return holding;
    }

    public boolean holdingUsable() {
        return holding().usable() instanceof HoldingAccount.Usable;
    }

    public @NotNull String holdingProblem() {
        HoldingAccount.Status status = holding().usable();
        return status instanceof HoldingAccount.Unusable unusable ? unusable.reason() : "";
    }

    public double balance(@NotNull Party party) {
        if (!available()) {
            return 0.0;
        }
        EconomyProvider provider = economy;
        return provider == null ? 0.0 : provider.getBalance(party);
    }

    public @NotNull PaymentResult transfer(@NotNull Party from, @NotNull Party to, double amount,
                                           @NotNull String memo, @Nullable UUID initiator) {
        if (!available()) {
            return new PaymentResult.Failure("Treasury is not available");
        }
        EconomyProvider provider = economy;
        if (provider == null) {
            return new PaymentResult.Failure("Treasury is not available");
        }
        try {
            return provider.transfer(from, to, amount, memo, initiator);
        } catch (RuntimeException failure) {
            return new PaymentResult.Failure(failure.getMessage() != null ? failure.getMessage() : failure.toString());
        }
    }

    public static @NotNull String format(double amount) {
        return CurrencyFormatter.format(amount);
    }

    /** Pays every due sale payout line from the holding account, claiming each line first. */
    public void payDuePayouts() {
        if (!available() || !holdingUsable()) {
            return;
        }
        Optional<Party> from = holding.party();
        if (from.isEmpty()) {
            return;
        }
        for (RealtyBackend.DuePayout payout : backend.duePayouts()) {
            try {
                OptionalInt claimed = backend.claimPayout(payout.id());
                if (claimed.isEmpty()) {
                    continue;
                }
                PaymentResult result = payout.amount() > 0
                        ? transfer(from.get(), payout.recipient(), payout.amount(),
                        "Sale payout (" + payout.source() + "): " + payout.regionName(), payout.buyerId())
                        : new PaymentResult.Success();
                switch (result) {
                    case PaymentResult.Success ignored -> backend.markPayoutPaid(payout.id());
                    case PaymentResult.Failure failure ->
                            backend.markPayoutFailed(payout.id(), failure.errorMessage());
                }
            } catch (RuntimeException failure) {
                logger.log(Level.WARNING, "Sale payout #" + payout.id() + " failed and will be retried", failure);
            }
        }
    }

    /** Pays every due refund from the holding account, claiming each refund first. */
    public void payDueRefunds() {
        if (!available() || !holdingUsable()) {
            return;
        }
        Optional<Party> from = holding.party();
        if (from.isEmpty()) {
            return;
        }
        for (RealtyBackend.DueRefund refund : backend.dueRefunds()) {
            try {
                OptionalInt claimed = backend.claimRefund(refund.id());
                if (claimed.isEmpty()) {
                    continue;
                }
                PaymentResult result = transfer(from.get(), Party.personal(refund.buyerId()), refund.amount(),
                        "Refund (" + refund.reason() + "): " + refund.regionName(), refund.buyerId());
                switch (result) {
                    case PaymentResult.Success ignored -> backend.markRefundPaid(refund.id());
                    case PaymentResult.Failure failure ->
                            backend.markRefundFailed(refund.id(), failure.errorMessage());
                }
            } catch (RuntimeException failure) {
                logger.log(Level.WARNING, "Refund #" + refund.id() + " failed and will be retried", failure);
            }
        }
    }
}
