package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.CurrencyFormatter;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.economy.HoldingAccount;
import io.github.md5sha256.realty.economy.HoldingWatch;
import io.github.md5sha256.realty.economy.PaymentResult;
import io.github.md5sha256.realty.economy.SaleSettlement;
import io.github.md5sha256.realty.event.RealtyEvents;
import io.github.md5sha256.realty.localisation.MessageKeys;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Periodic background settlement, mirroring the Paper scheduler task: watches the holding account,
 * settles expired auction bidding windows and payments, finishes pending sales, pays due payouts
 * and refunds, expires/terminates leaseholds and removes swept subregions. Also triggers the
 * periodic firm-closure/plot-access sync. WorldGuard changes are bounced onto the server thread.
 */
public final class Sweeper {

    private final Realty realty;
    private final Logger logger;
    private volatile @Nullable ScheduledExecutorService executor;
    private int ticksSinceAccessSync;

    public Sweeper(@NotNull Realty realty, @NotNull Logger logger) {
        this.realty = realty;
        this.logger = logger;
    }

    public synchronized void start(@NotNull MinecraftServer server, int intervalTicks) {
        stop();
        if (intervalTicks <= 0) {
            logger.info("Realty settlement sweep disabled (settlement.sweep-interval-ticks is 0).");
            return;
        }
        ScheduledExecutorService service = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Realty-Settlement");
            thread.setDaemon(true);
            return thread;
        });
        long periodMs = intervalTicks * 50L;
        service.scheduleWithFixedDelay(() -> {
            try {
                runOnce(server);
            } catch (Throwable failure) {
                logger.log(Level.WARNING, "Realty settlement sweep failed; it will run again next interval", failure);
            }
        }, periodMs, periodMs, TimeUnit.MILLISECONDS);
        this.executor = service;
        logger.info("Realty settlement sweep running every " + intervalTicks + " ticks.");
    }

    public synchronized void stop() {
        ScheduledExecutorService service = this.executor;
        if (service != null) {
            service.shutdownNow();
            this.executor = null;
        }
    }

    public void runOnce(@NotNull MinecraftServer server) {
        RealtyBackend backend = realty.backend();
        EconomyService economy = realty.economy();
        if (backend == null || economy == null || !realty.ready()) {
            return;
        }
        if (economy.available()) {
            HoldingWatch watch = economy.holdingWatch();
            if (watch != null) {
                watch.check();
            }
        }
        PartyNames names = realty.partyNames();
        RealtyEvents events = realty.events();

        for (RealtyBackend.ExpiredBiddingAuction expired : backend.clearExpiredBiddingAuctions()) {
            RealtyBackend.Placed winner = expired.winner();
            if (winner != null) {
                logger.info("Auction for region '" + expired.worldGuardRegionId() + "' ended: winner "
                        + names.display(winner.party()) + " owes " + CurrencyFormatter.format(expired.totalDue())
                        + " by " + expired.paymentDeadline() + ".");
                realty.mainThread().execute(() -> {
                    RegionOps.RegionRef region = regionRef(server, expired.worldId(), expired.worldGuardRegionId());
                    realty.notifications().toPlaced(java.util.List.of(winner), region,
                            MessageKeys.NOTIFICATION_AUCTION_WON,
                            realty.messages().messageFor(MessageKeys.NOTIFICATION_AUCTION_WON,
                                    Placeholder.unparsed("region", expired.worldGuardRegionId()),
                                    Placeholder.unparsed("total", CurrencyFormatter.format(expired.totalDue())),
                                    Placeholder.unparsed("price", CurrencyFormatter.format(expired.price())),
                                    Deadlines.placeholder(realty.messages(), realty.config().settings().dateFormat(),
                                            expired.paymentDeadline())));
                    if (region != null) {
                        realty.profiles().redrawRegion(expired.worldGuardRegionId(), expired.worldId());
                    }
                });
            } else {
                logger.info("Auction for region '" + expired.worldGuardRegionId() + "' ended with no bids.");
                realty.mainThread().execute(() -> {
                    RegionOps.RegionRef region = regionRef(server, expired.worldId(), expired.worldGuardRegionId());
                    realty.notifications().notifyParty(Party.personal(expired.auctioneerId()), region,
                            MessageKeys.NOTIFICATION_AUCTION_ENDED_NO_BIDS,
                            Placeholder.unparsed("region", expired.worldGuardRegionId()));
                    if (region != null) {
                        realty.profiles().redrawRegion(expired.worldGuardRegionId(), expired.worldId());
                    }
                });
            }
        }

        SaleSettlement settlement = economy.settlement();
        for (RealtyBackend.ExpiredBidPayment payment : backend.clearExpiredBidPayments()) {
            SaleSettlement.ExpiryRefund refund = settleExpiry(settlement, payment.refundId(), payment.bidder(),
                    payment.refundAmount(), payment.regionId(), payment.worldId(), "bid-expired");
            logger.info("Auction payment by " + names.display(payment.bidder().party()) + " for region '"
                    + payment.regionId() + "' expired" + (payment.refundAmount() > 0
                    ? "; refund of " + CurrencyFormatter.format(payment.refundAmount()) + (refund.paid() ? " paid." : " owed.") : "."));
            realty.mainThread().execute(() -> {
                RegionOps.RegionRef region = regionRef(server, payment.worldId(), payment.regionId());
                events.fire(new RealtyEvents.AuctionPaymentExpired(region, payment.regionId(), payment.bidder(),
                        refund.amount(), refund.paid(), payment.oldRules()));
                realty.profiles().redrawRegion(payment.regionId(), payment.worldId());
            });
        }
        for (RealtyBackend.ExpiredOfferPayment payment : backend.clearExpiredOfferPayments()) {
            SaleSettlement.ExpiryRefund refund = settleExpiry(settlement, payment.refundId(), payment.offerer(),
                    payment.refundAmount(), payment.regionId(), payment.worldId(), "offer-expired");
            logger.info("Offer payment by " + names.display(payment.offerer().party()) + " for region '"
                    + payment.regionId() + "' expired" + (payment.refundAmount() > 0
                    ? "; refund of " + CurrencyFormatter.format(payment.refundAmount()) + (refund.paid() ? " paid." : " owed.") : "."));
            realty.mainThread().execute(() -> {
                RegionOps.RegionRef region = regionRef(server, payment.worldId(), payment.regionId());
                events.fire(new RealtyEvents.OfferPaymentExpired(region, payment.regionId(), payment.offerer(),
                        refund.amount(), refund.paid(), payment.oldRules()));
            });
        }

        for (RealtyBackend.PendingFinalize pending : backend.listFullyPaidUnfinalized()) {
            try {
                boolean applied = pending.kind() == RealtyBackend.PendingFinalize.Kind.BID
                        ? backend.finalizeBidPurchase(pending.regionId(), pending.worldId(), pending.buyer())
                        : backend.finalizeOfferPurchase(pending.regionId(), pending.worldId(), pending.buyer());
                if (applied) {
                    logger.info("Finished pending " + pending.kind().name().toLowerCase() + " sale of region '"
                            + pending.regionId() + "' to " + names.display(pending.buyer()) + ".");
                    realty.mainThread().execute(() -> {
                        applyOwner(server, pending.worldId(), pending.regionId(),
                                Party.playerUuidOf(pending.buyer()).orElse(pending.placedBy()));
                        events.fire(new RealtyEvents.OwnershipTransferred(
                                regionRef(server, pending.worldId(), pending.regionId()), pending.buyer(),
                                pending.placedBy(), pending.titleHolder(), pending.kind().name().toLowerCase()));
                        realty.profiles().redrawRegion(pending.regionId(), pending.worldId());
                    });
                }
            } catch (RuntimeException failure) {
                logger.log(Level.WARNING, "Could not finish the pending sale of region '" + pending.regionId()
                        + "'; it will be tried again", failure);
            }
        }

        if (settlement != null) {
            settlement.payOutDue();
            settlement.retryRefunds();
            try {
                settlement.reportStuckInstalments();
            } catch (RuntimeException failure) {
                logger.log(Level.WARNING, "Could not check for stuck instalments", failure);
            }
        }

        for (RealtyBackend.ExpiredLeasehold expired : backend.clearExpiredLeaseholds()) {
            logger.info("Leasehold for region '" + expired.worldGuardRegionId() + "' held by "
                    + names.playerName(expired.tenantId()) + " expired.");
            realty.mainThread().execute(() -> {
                applyOwner(server, expired.worldId(), expired.worldGuardRegionId(), null);
                RegionOps.RegionRef region = regionRef(server, expired.worldId(), expired.worldGuardRegionId());
                events.fire(new RealtyEvents.LeaseExpired(expired.worldGuardRegionId(), expired.worldId(),
                        Party.personal(expired.tenantId()), expired.landlord(), expired.worldGuardRegionId()));
                realty.profiles().redrawRegion(expired.worldGuardRegionId(), expired.worldId());
            });
        }
        for (RealtyBackend.TerminatedLeasehold terminated : backend.clearTerminatedLeaseholds()) {
            double refund = terminated.refund();
            if (refund > 0) {
                PaymentResult result = economy.transfer(terminated.landlord(), Party.personal(terminated.tenantId()),
                        refund, "Lease Termination Refund: " + terminated.worldGuardRegionId(), terminated.tenantId());
                if (result instanceof PaymentResult.Failure failure) {
                    logger.severe("Could not refund " + CurrencyFormatter.format(refund) + " to "
                            + names.playerName(terminated.tenantId()) + " for terminated lease '"
                            + terminated.worldGuardRegionId() + "': " + failure.errorMessage()
                            + ". Refund them manually.");
                }
            }
            realty.mainThread().execute(() -> {
                applyOwner(server, terminated.worldId(), terminated.worldGuardRegionId(), null);
                RegionOps.RegionRef region = regionRef(server, terminated.worldId(), terminated.worldGuardRegionId());
                events.fire(new RealtyEvents.LeaseTerminated(terminated.worldGuardRegionId(), terminated.worldId(),
                        Party.personal(terminated.tenantId()), terminated.landlord(), refund,
                        terminated.worldGuardRegionId()));
                realty.profiles().redrawRegion(terminated.worldGuardRegionId(), terminated.worldId());
            });
        }
        for (RealtyBackend.DeletedLeasehold deleted : backend.deleteMarkedVacantLeaseholds()) {
            logger.info("Removed subregion '" + deleted.worldGuardRegionId() + "' that was marked for deletion.");
            realty.mainThread().execute(() -> {
                if (RegionOps.worldGuardAvailable()) {
                    ServerLevel level = RegionOps.levelForWorldId(server, deleted.worldId());
                    if (level != null) {
                        try {
                            WorldGuardBridge.remove(level, deleted.worldGuardRegionId());
                        } catch (Throwable failure) {
                            logger.log(Level.WARNING, "Could not remove WorldGuard subregion '"
                                    + deleted.worldGuardRegionId() + "'", failure);
                        }
                    }
                }
                events.fire(new RealtyEvents.ScheduledSubregionDeleted(deleted.worldGuardRegionId(), deleted.worldId(),
                        deleted.landlord(), deleted.worldGuardRegionId()));
            });
        }

        maybeSyncPlotAccess();
    }

    private void maybeSyncPlotAccess() {
        int intervalTicks = realty.config().sweepIntervalTicks();
        if (intervalTicks <= 0) {
            return;
        }
        long syncSeconds = realty.config().settings().plotAccessSyncSeconds();
        long sweepsPerSync = Math.max(1, (syncSeconds * 20L) / intervalTicks);
        ticksSinceAccessSync++;
        if (ticksSinceAccessSync < sweepsPerSync) {
            return;
        }
        ticksSinceAccessSync = 0;
        realty.firmClosure().passOn().thenCompose(ignored -> realty.plotAccess().syncAll())
                .whenComplete((report, failure) -> {
                    if (failure != null) {
                        logger.log(Level.WARNING, "Periodic plot access sync failed; it will be tried again", failure);
                    } else if (report != null && !report.problems().isEmpty()) {
                        report.problems().forEach(problem -> logger.warning("Plot access: " + problem
                                + ". Where people could not be read, nobody is added or removed."));
                    }
                });
    }

    private SaleSettlement.ExpiryRefund settleExpiry(@Nullable SaleSettlement settlement, @Nullable Integer refundId,
                                                     RealtyBackend.Placed buyer, double amount, String regionName,
                                                     @Nullable UUID worldId, String reason) {
        if (settlement == null) {
            return new SaleSettlement.ExpiryRefund(amount, false);
        }
        try {
            return settlement.settleExpiry(refundId, buyer, amount, regionName, worldId, reason);
        } catch (RuntimeException failure) {
            logger.log(Level.SEVERE, "Settling refund #" + refundId + " of " + CurrencyFormatter.format(amount)
                    + " to " + buyer.party() + " for " + regionName + " failed", failure);
            return new SaleSettlement.ExpiryRefund(amount, false);
        }
    }

    private @Nullable RegionOps.RegionRef regionRef(MinecraftServer server, @Nullable UUID worldId, String regionId) {
        if (worldId == null) {
            return null;
        }
        ServerLevel level = RegionOps.levelForWorldId(server, worldId);
        if (level == null) {
            return null;
        }
        WorldGuardBridge.RegionBounds bounds = RegionOps.worldGuardAvailable()
                ? WorldGuardBridge.region(level, regionId) : null;
        return new RegionOps.RegionRef(level, worldId, regionId, bounds);
    }

    private void applyOwner(@NotNull MinecraftServer server, @NotNull UUID worldId, @NotNull String regionId,
                            @Nullable UUID owner) {
        if (!RegionOps.worldGuardAvailable()) {
            return;
        }
        ServerLevel level = RegionOps.levelForWorldId(server, worldId);
        if (level == null) {
            return;
        }
        RealtyBackend backend = realty.backend();
        RegionOps.syncOwner(level, regionId, owner);
        if (owner != null && backend != null) {
            RegionOps.updateChildLandlords(level, regionId, backend, owner);
        }
    }
}
