package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.api.CurrencyFormatter;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.economy.EconomyProvider;
import io.github.md5sha256.realty.economy.HoldingAccount;
import io.github.md5sha256.realty.economy.HoldingWatch;
import io.github.md5sha256.realty.economy.PartyWallets;
import io.github.md5sha256.realty.economy.PaymentResult;
import io.github.md5sha256.realty.economy.SaleSettlement;
import io.github.md5sha256.realty.economy.TreasuryEconomyProvider;
import io.github.md5sha256.realty.economy.TreasuryHoldingAccount;
import io.github.md5sha256.realty.event.RealtyEvents;
import io.paradaux.treasury.api.TreasuryApi;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Economy plumbing for the NeoForge layer: wraps the copied Treasury-backed
 * {@link EconomyProvider}, Realty's holding account, and the due payout/refund settlement.
 * Treasury is resolved lazily so Realty can still start (and retry later) if Treasury's API is not
 * ready at construction time.
 */
public final class EconomyService {

    private final RealtyBackend backend;
    private final Logger logger;
    private final boolean holdingEnabled;
    private final RealtyEvents events;
    private volatile @Nullable TreasuryApi treasury;
    private volatile @Nullable EconomyProvider economy;
    private volatile @Nullable PartyWallets wallets;
    private volatile HoldingAccount holding = HoldingAccount.none("Treasury is not available");
    private volatile @Nullable String holdingFailure;
    private volatile @Nullable SaleSettlement settlement;
    private volatile @Nullable HoldingWatch holdingWatch;

    public EconomyService(@NotNull RealtyBackend backend, boolean holdingEnabled, @NotNull RealtyEvents events,
                          @NotNull Logger logger) {
        this.backend = backend;
        this.logger = logger;
        this.holdingEnabled = holdingEnabled;
        this.events = events;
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
            try {
                this.holding = TreasuryHoldingAccount.create(api, logger);
            } catch (Throwable failure) {
                this.holdingFailure = failure.getMessage() != null ? failure.getMessage() : failure.toString();
                logger.log(Level.WARNING, "Could not set up Realty's Treasury holding account: "
                        + this.holdingFailure);
                this.holding = HoldingAccount.none("the holding account could not be set up: " + this.holdingFailure);
            }
        } else {
            this.holding = HoldingAccount.none("the holding account is disabled in config/realty/config.yml");
        }
        this.settlement = new SaleSettlement(this.economy, this.backend, this.holding, this.events, logger);
        this.holdingWatch = new HoldingWatch(this.holding, this.backend, logger);
    }

    /** Re-checks Treasury availability (after a reload or Treasury becoming ready later). */
    public void refresh() {
        tryInitialize();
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

    public @Nullable EconomyProvider provider() {
        if (economy == null) {
            tryInitialize();
        }
        return economy;
    }

    public @NotNull HoldingAccount holding() {
        if (economy == null) {
            tryInitialize();
        }
        return holding;
    }

    public @Nullable String holdingFailure() {
        return holdingFailure;
    }

    public boolean holdingUsable() {
        return holding().usable() instanceof HoldingAccount.Usable;
    }

    public @NotNull String holdingProblem() {
        HoldingAccount.Status status = holding().usable();
        return status instanceof HoldingAccount.Unusable unusable ? unusable.reason() : "";
    }

    public @Nullable SaleSettlement settlement() {
        if (economy == null) {
            tryInitialize();
        }
        return settlement;
    }

    public @Nullable HoldingWatch holdingWatch() {
        if (economy == null) {
            tryInitialize();
        }
        return holdingWatch;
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

    public @NotNull PaymentResult transferAuctionProceeds(@NotNull Party from, @NotNull Party to, double amount,
                                                          @NotNull String memo, @Nullable UUID initiator) {
        if (!available() || economy == null) {
            return new PaymentResult.Failure("Treasury is not available");
        }
        try {
            return economy.transferAuctionProceeds(from, to, amount, memo, initiator);
        } catch (RuntimeException failure) {
            return new PaymentResult.Failure(failure.getMessage() != null ? failure.getMessage() : failure.toString());
        }
    }

    public static @NotNull String format(double amount) {
        return CurrencyFormatter.format(amount);
    }
}
