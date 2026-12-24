package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.economy.PaymentResult;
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
 * Periodic background settlement, mirroring the Paper scheduler tasks: settles expired auction
 * bidding windows, expired bid/offer payments, fully-paid sales whose finalize is pending, expired
 * and terminated leaseholds, and pays due sale payouts and refunds from the holding account.
 * WorldGuard changes are bounced onto the server thread.
 */
public final class Sweeper {

    private final Realty realty;
    private final Logger logger;
    private volatile @Nullable ScheduledExecutorService executor;

    public Sweeper(@NotNull Realty realty, @NotNull Logger logger) {
        this.realty = realty;
        this.logger = logger;
    }

    public synchronized void start(@NotNull MinecraftServer server, int intervalTicks) {
        stop();
        if (intervalTicks <= 0) {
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
        if (backend == null || economy == null) {
            return;
        }
        PartyNames names = realty.partyNames();

        for (RealtyBackend.ExpiredBiddingAuction expired : backend.clearExpiredBiddingAuctions()) {
            if (expired.winner() != null) {
                logger.info("Auction for region '" + expired.worldGuardRegionId() + "' ended: winner "
                        + names.display(expired.winner().party()) + " owes "
                        + EconomyService.format(expired.totalDue()) + " by " + expired.paymentDeadline() + ".");
            } else {
                logger.info("Auction for region '" + expired.worldGuardRegionId() + "' ended with no bids.");
            }
        }
        for (RealtyBackend.ExpiredBidPayment expired : backend.clearExpiredBidPayments()) {
            logger.info("Auction payment by " + names.display(expired.bidder().party()) + " for region '"
                    + expired.regionId() + "' expired" + (expired.refundAmount() > 0
                    ? "; refund of " + EconomyService.format(expired.refundAmount()) + " is owed." : "."));
        }
        for (RealtyBackend.ExpiredOfferPayment expired : backend.clearExpiredOfferPayments()) {
            logger.info("Offer payment by " + names.display(expired.offerer().party()) + " for region '"
                    + expired.regionId() + "' expired" + (expired.refundAmount() > 0
                    ? "; refund of " + EconomyService.format(expired.refundAmount()) + " is owed." : "."));
        }
        for (RealtyBackend.PendingFinalize pending : backend.listFullyPaidUnfinalized()) {
            try {
                boolean applied = pending.kind() == RealtyBackend.PendingFinalize.Kind.BID
                        ? backend.finalizeBidPurchase(pending.regionId(), pending.worldId(), pending.buyer())
                        : backend.finalizeOfferPurchase(pending.regionId(), pending.worldId(), pending.buyer());
                if (applied) {
                    logger.info("Finished pending " + pending.kind().name().toLowerCase() + " sale of region '"
                            + pending.regionId() + "' to " + names.display(pending.buyer()) + ".");
                    applyOwnerOnServerThread(server, pending.worldId(), pending.regionId(),
                            Party.playerUuidOf(pending.buyer()).orElse(pending.placedBy()));
                }
            } catch (RuntimeException failure) {
                logger.log(Level.WARNING, "Could not finish the pending sale of region '" + pending.regionId()
                        + "'; it will be tried again", failure);
            }
        }
        for (RealtyBackend.ExpiredLeasehold expired : backend.clearExpiredLeaseholds()) {
            logger.info("Leasehold for region '" + expired.worldGuardRegionId() + "' held by "
                    + names.playerName(expired.tenantId()) + " expired.");
            applyOwnerOnServerThread(server, expired.worldId(), expired.worldGuardRegionId(), null);
        }
        for (RealtyBackend.TerminatedLeasehold terminated : backend.clearTerminatedLeaseholds()) {
            double refund = terminated.refund();
            if (refund > 0) {
                PaymentResult result = economy.transfer(terminated.landlord(), Party.personal(terminated.tenantId()),
                        refund, "Lease Termination Refund: " + terminated.worldGuardRegionId(), terminated.tenantId());
                if (result instanceof PaymentResult.Failure failure) {
                    logger.severe("Could not refund " + EconomyService.format(refund) + " to "
                            + names.playerName(terminated.tenantId()) + " for terminated lease '"
                            + terminated.worldGuardRegionId() + "': " + failure.errorMessage()
                            + ". Refund them manually.");
                }
            }
            applyOwnerOnServerThread(server, terminated.worldId(), terminated.worldGuardRegionId(), null);
        }
        economy.payDuePayouts();
        economy.payDueRefunds();
    }

    private void applyOwnerOnServerThread(@NotNull MinecraftServer server, @NotNull UUID worldId,
                                          @NotNull String regionId, @Nullable UUID owner) {
        if (!RegionOps.worldGuardAvailable()) {
            return;
        }
        ServerLevel level = RegionOps.levelForWorldId(server, worldId);
        if (level == null) {
            return;
        }
        RealtyBackend backend = realty.backend();
        server.execute(() -> {
            RegionOps.syncOwner(level, regionId, owner);
            if (owner != null && backend != null) {
                RegionOps.updateChildLandlords(level, regionId, backend, owner);
            }
        });
    }
}
