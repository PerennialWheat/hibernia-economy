package io.github.md5sha256.realty.economy;

import io.github.md5sha256.realty.api.CurrencyFormatter;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.api.RealtyBackend.DuePayout;
import io.github.md5sha256.realty.api.RealtyBackend.DueRefund;
import io.github.md5sha256.realty.database.RealtyBackendImpl;
import io.github.md5sha256.realty.event.RealtyEvents;
import io.github.md5sha256.realty.fees.SaleFeeResolver;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Moves the money held for sales out of the holding account: payouts to the seller and fee
 * recipients, and refunds to buyers whose sale fell through. Every line is claimed in the database
 * before its transfer; a failed transfer is recorded and retried by the sweep.
 */
public final class SaleSettlement {

    private final EconomyProvider economy;
    private final RealtyBackend backend;
    private final HoldingAccount holding;
    private final RealtyEvents events;
    private final Logger log;

    public SaleSettlement(@NotNull EconomyProvider economy, @NotNull RealtyBackend backend,
                          @NotNull HoldingAccount holding, @NotNull RealtyEvents events, @NotNull Logger log) {
        this.economy = economy;
        this.backend = backend;
        this.holding = holding;
        this.events = events;
        this.log = log;
    }

    public record ExpiryRefund(double amount, boolean paid) {
    }

    public void payOutDue() {
        Optional<Party> from = this.holding.party();
        if (from.isEmpty()) {
            return;
        }
        List<DuePayout> due;
        try {
            due = this.backend.duePayouts();
        } catch (RuntimeException ex) {
            this.log.log(Level.WARNING, "Could not read the sale payouts due; they will be tried again", ex);
            return;
        }
        for (DuePayout payout : due) {
            try {
                payOut(from.get(), payout);
            } catch (RuntimeException ex) {
                this.log.log(Level.SEVERE, "Sale payout #" + payout.id() + " of " + describe(payout)
                        + " was interrupted; check whether it was paid", ex);
            }
        }
    }

    private void payOut(@NotNull Party from, @NotNull DuePayout payout) {
        OptionalInt claimed = this.backend.claimPayout(payout.id());
        if (claimed.isEmpty()) {
            return;
        }
        int attempts = claimed.getAsInt();
        boolean auctionProceeds = payout.auction() && SaleFeeResolver.LINE_PROCEEDS.equals(payout.lineKind());
        PaymentResult result = payout.amount() > 0
                ? transfer(from, payout.recipient(), payout.amount(),
                        "Sale payout (" + payout.source() + "): " + payout.regionName(), auctionProceeds, null)
                : new PaymentResult.Success();
        switch (result) {
            case PaymentResult.Success ignored -> {
                markPaid(() -> this.backend.markPayoutPaid(payout.id()),
                        "Sale payout #" + payout.id() + " of " + describe(payout));
                if (SaleFeeResolver.LINE_FEE.equals(payout.lineKind())) {
                    this.events.fire(new RealtyEvents.FeePaid(payout.regionName(), payout.worldId(), payout.source(),
                            payout.recipient(), payout.amount(), payout.buyer(), payout.placedBy()));
                } else if (SaleFeeResolver.LINE_PROCEEDS.equals(payout.lineKind())) {
                    this.events.fire(new RealtyEvents.SaleProceedsPaid(payout.regionName(), payout.worldId(),
                            payout.recipient(), payout.salePrice(), payout.amount(), payout.buyer(),
                            payout.placedBy()));
                }
            }
            case PaymentResult.Failure failure -> {
                this.backend.markPayoutFailed(payout.id(), failure.errorMessage());
                if (attempts + 1 == RealtyBackendImpl.MAX_PAYOUT_ATTEMPTS) {
                    this.log.severe("Sale payout #" + payout.id() + " of " + describe(payout) + " failed for the "
                            + RealtyBackendImpl.MAX_PAYOUT_ATTEMPTS + "th time (" + failure.errorMessage()
                            + ") and will not be tried again. Pay it by hand from the holding account.");
                }
            }
        }
    }

    public @NotNull ExpiryRefund settleExpiry(@Nullable Integer refundId, @NotNull RealtyBackend.Placed buyer,
                                              double amount, @NotNull String regionName, @Nullable UUID worldId,
                                              @NotNull String reason) {
        if (refundId == null) {
            return new ExpiryRefund(0, false);
        }
        Optional<Party> from = this.holding.party();
        if (from.isEmpty()) {
            this.log.warning("A refund of " + CurrencyFormatter.format(amount) + " to " + buyer.party() + " for "
                    + regionName + " waits for a holding account");
            return new ExpiryRefund(amount, false);
        }
        boolean paid = payRefund(from.get(), new DueRefund(refundId, buyer.party(), buyer.placedBy(), amount,
                regionName, worldId, reason, 0), false);
        return new ExpiryRefund(amount, paid);
    }

    public void retryRefunds() {
        Optional<Party> from = this.holding.party();
        if (from.isEmpty()) {
            return;
        }
        List<DueRefund> due;
        try {
            due = this.backend.dueRefunds();
        } catch (RuntimeException ex) {
            this.log.log(Level.WARNING, "Could not read the refunds due; they will be tried again", ex);
            return;
        }
        for (DueRefund refund : due) {
            try {
                payRefund(from.get(), refund, true);
            } catch (RuntimeException ex) {
                this.log.log(Level.SEVERE, "Refund #" + refund.id() + " of " + describe(refund)
                        + " was interrupted; check whether it was paid", ex);
            }
        }
    }

    private boolean payRefund(@NotNull Party from, @NotNull DueRefund refund, boolean retry) {
        OptionalInt claimed = this.backend.claimRefund(refund.id());
        if (claimed.isEmpty()) {
            return false;
        }
        int attempts = claimed.getAsInt();
        PaymentResult result = transfer(from, refund.buyer(), refund.amount(),
                refundMessage(refund.reason(), refund.regionName()), false, refund.placedBy());
        switch (result) {
            case PaymentResult.Success ignored -> {
                markPaid(() -> this.backend.markRefundPaid(refund.id()), "Refund #" + refund.id() + " of "
                        + describe(refund));
                this.events.fire(new RealtyEvents.RefundPaid(refund.buyer(), refund.placedBy(), refund.amount(),
                        refund.regionName(), refund.worldId(), refund.reason(), retry));
                return true;
            }
            case PaymentResult.Failure failure -> {
                this.backend.markRefundFailed(refund.id(), failure.errorMessage());
                if (attempts == 0) {
                    this.log.warning("Refund #" + refund.id() + " of " + describe(refund) + " failed ("
                            + failure.errorMessage() + ") and will be tried again");
                }
                if (attempts + 1 == RealtyBackendImpl.MAX_PAYOUT_ATTEMPTS) {
                    this.log.severe("Refund #" + refund.id() + " of " + describe(refund) + " failed for the "
                            + RealtyBackendImpl.MAX_PAYOUT_ATTEMPTS + "th time (" + failure.errorMessage()
                            + ") and will not be tried again. Pay it by hand from the holding account.");
                }
                return false;
            }
        }
    }

    public static final int STUCK_INSTALMENT_MINUTES = 10;
    private final Set<String> reportedStuck = ConcurrentHashMap.newKeySet();

    public void reportStuckInstalments() {
        for (RealtyBackend.StuckInstalment stuck : this.backend.stuckInstalments(STUCK_INSTALMENT_MINUTES)) {
            String key = stuck.kind() + ":" + stuck.saleId() + ":" + stuck.pendingSince();
            if (!this.reportedStuck.add(key)) {
                continue;
            }
            String table = stuck.kind() == RealtyBackend.PendingFinalize.Kind.BID
                    ? "FreeholdContractBidPayment (bidId " : "FreeholdContractOfferPayment (offerId ";
            this.log.severe("An instalment of " + CurrencyFormatter.format(stuck.amount()) + " by "
                    + stuck.buyer() + " towards " + stuck.regionId() + " has been pending since "
                    + stuck.pendingSince() + ": its transfer may or may not have gone through. It is not credited"
                    + " or refunded automatically, and the payment deadline is suspended until an admin clears it."
                    + " Check the economy's ledger, then in " + table + stuck.saleId() + ") either add"
                    + " pendingPayment to currentPayment (the money arrived) or set it to 0 (it did not), and"
                    + " clear pendingSince. If that completes the payment, the scheduler finishes a sale under the"
                    + " new rules; a sale from before sale fees (oldRules) must also be finalized by hand.");
        }
    }

    public void reportStuck() {
        List<DuePayout> payouts = this.backend.stuckPayouts();
        List<DueRefund> refunds = this.backend.stuckRefunds();
        if (payouts.isEmpty() && refunds.isEmpty()) {
            return;
        }
        StringBuilder message = new StringBuilder("These sale payments were being paid when Realty last stopped,"
                + " and whether the money moved is unknown. Check each in the economy's ledger; they are not"
                + " retried automatically:");
        for (DuePayout payout : payouts) {
            message.append("\n  payout #").append(payout.id()).append(": ").append(describe(payout));
        }
        for (DueRefund refund : refunds) {
            message.append("\n  refund #").append(refund.id()).append(": ").append(describe(refund));
        }
        this.log.severe(message.toString());
    }

    private @NotNull PaymentResult transfer(@NotNull Party from, @NotNull Party to, double amount,
                                            @NotNull String ledgerMessage, boolean auctionProceeds,
                                            @Nullable UUID initiator) {
        try {
            return auctionProceeds
                    ? this.economy.transferAuctionProceeds(from, to, amount, ledgerMessage, initiator)
                    : this.economy.transfer(from, to, amount, ledgerMessage, initiator);
        } catch (RuntimeException ex) {
            return new PaymentResult.Failure(ex.getMessage() != null ? ex.getMessage() : ex.toString());
        }
    }

    private void markPaid(@NotNull Runnable mark, @NotNull String what) {
        try {
            mark.run();
        } catch (RuntimeException ex) {
            this.log.log(Level.SEVERE, what + " was paid, but recording it failed. It stays claimed and will"
                    + " not be paid again; mark it paid by hand.", ex);
        }
    }

    private static @NotNull String refundMessage(@NotNull String reason, @NotNull String regionName) {
        return "Sale refund (" + reason + "): " + regionName;
    }

    private static @NotNull String describe(@NotNull DuePayout payout) {
        return CurrencyFormatter.format(payout.amount()) + " (" + payout.lineKind() + ", " + payout.source()
                + ") to " + payout.recipient() + " for " + payout.regionName() + ", bought by " + payout.buyer();
    }

    private static @NotNull String describe(@NotNull DueRefund refund) {
        return CurrencyFormatter.format(refund.amount()) + " to " + refund.buyer() + " for "
                + refund.regionName() + " (" + refund.reason() + ")";
    }
}
