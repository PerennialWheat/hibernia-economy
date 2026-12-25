package io.github.md5sha256.realty.event;

import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.neoforge.RegionOps;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Lightweight in-process event dispatcher for Realty's post-commit lifecycle events. On Paper these
 * are Bukkit events; on NeoForge they are plain records delivered synchronously to registered
 * listeners (notifications, sign/profile redraw). Events are fired on the server thread.
 */
public final class RealtyEvents {

    private static final Logger LOG = Logger.getLogger("Realty");
    private final Map<Class<?>, List<Consumer<Object>>> listeners = new ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    public <T> void on(@NotNull Class<T> type, @NotNull Consumer<T> listener) {
        listeners.computeIfAbsent(type, ignored -> new CopyOnWriteArrayList<>())
                .add(event -> listener.accept((T) event));
    }

    public void fire(@NotNull Object event) {
        List<Consumer<Object>> registered = listeners.get(event.getClass());
        if (registered == null) {
            return;
        }
        for (Consumer<Object> listener : registered) {
            try {
                listener.accept(event);
            } catch (Throwable failure) {
                LOG.log(Level.WARNING, "A Realty listener failed for " + event.getClass().getSimpleName(), failure);
            }
        }
    }

    // --- Notifications and settlement ---

    public record Notification(@NotNull List<UUID> targets, @NotNull String key,
                               @NotNull Component message, @Nullable RegionOps.RegionRef region) {
    }

    public record FeePaid(@NotNull String regionId, @Nullable UUID worldId, @NotNull String source,
                          @NotNull Party recipient, double amount, @NotNull Party buyer,
                          @NotNull UUID placedBy) {
    }

    public record SaleProceedsPaid(@NotNull String regionId, @Nullable UUID worldId, @NotNull Party seller,
                                   double salePrice, double amount, @NotNull Party buyer,
                                   @NotNull UUID placedBy) {
    }

    public record RefundPaid(@NotNull Party buyer, @NotNull UUID placedBy, double amount,
                             @NotNull String regionId, @Nullable UUID worldId, @NotNull String reason,
                             boolean retry) {
    }

    // --- Sale / lease lifecycle (for counterparty notifications) ---

    public record RegionBought(@Nullable RegionOps.RegionRef region, @NotNull Party newTitleHolder,
                               @NotNull UUID placedBy, @Nullable Party previousTitleHolder, double price) {
    }

    public record OwnershipTransferred(@Nullable RegionOps.RegionRef region, @NotNull Party newTitleHolder,
                                       @NotNull UUID placedBy, @Nullable Party previousTitleHolder,
                                       @NotNull String source) {
    }

    public record RegionRented(@Nullable RegionOps.RegionRef region, @NotNull Party tenant, @NotNull Party landlord,
                               double price, @Nullable UUID placedBy) {
    }

    public record RegionUnrented(@Nullable RegionOps.RegionRef region, @NotNull Party tenant, @NotNull Party landlord,
                                 double refund, @Nullable UUID placedBy) {
    }

    public record LeaseExpired(@NotNull String regionId, @Nullable UUID worldId, @NotNull Party tenant,
                               @NotNull Party landlord, @NotNull String regionName) {
    }

    public record LeaseModificationProposed(@Nullable RegionOps.RegionRef region, @NotNull String proposerRole,
                                            @Nullable UUID proposerId, @NotNull Party landlord,
                                            @Nullable UUID tenantId, boolean active) {
    }

    public record LeaseModificationResolved(@Nullable RegionOps.RegionRef region, @NotNull String resolution,
                                            @NotNull String proposerRole, @NotNull Party landlord,
                                            @Nullable UUID tenantId) {
    }

    public record LeaseTerminationScheduled(@Nullable RegionOps.RegionRef region, @NotNull Party landlord,
                                            @Nullable UUID tenantId, @NotNull String terminatedByRole,
                                            @NotNull LocalDateTime effectiveDate, double charged) {
    }

    public record LeaseTerminationCancelled(@Nullable RegionOps.RegionRef region, @NotNull Party landlord,
                                            @Nullable UUID tenantId, @NotNull String terminatedByRole) {
    }

    public record LeaseTerminated(@NotNull String regionId, @Nullable UUID worldId, @NotNull Party tenant,
                                  @NotNull Party landlord, double refund, @NotNull String regionName) {
    }

    public record ScheduledSubregionDeleted(@NotNull String regionId, @Nullable UUID worldId, @NotNull Party landlord,
                                            @NotNull String regionName) {
    }

    public record OfferPlaced(@Nullable RegionOps.RegionRef region, @NotNull Party offerer, @NotNull Party titleHolder,
                              double price) {
    }

    public record OfferWithdrawn(@Nullable RegionOps.RegionRef region, @NotNull Party offerer,
                                 @Nullable Party titleHolder) {
    }

    public record OfferAccepted(@Nullable RegionOps.RegionRef region, @NotNull RealtyBackend.Placed offerer,
                                double price, double totalDue, @Nullable LocalDateTime paymentDeadline) {
    }

    public record OfferRejected(@Nullable RegionOps.RegionRef region, @NotNull RealtyBackend.Placed offerer) {
    }

    public record AuctionBidPlaced(@Nullable RegionOps.RegionRef region, double bidAmount,
                                   @Nullable RealtyBackend.Placed previousBidder) {
    }

    public record AuctionCancelled(@Nullable RegionOps.RegionRef region, @NotNull List<RealtyBackend.Placed> bidders) {
    }

    public record AuctionPaymentExpired(@Nullable RegionOps.RegionRef region, @NotNull String regionId,
                                        @NotNull RealtyBackend.Placed bidder, double refundAmount,
                                        boolean refundPaid, boolean oldRules) {
    }

    public record OfferPaymentExpired(@Nullable RegionOps.RegionRef region, @NotNull String regionId,
                                      @NotNull RealtyBackend.Placed offerer, double refundAmount,
                                      boolean refundPaid, boolean oldRules) {
    }

    public record RegionRenamed(@Nullable RegionOps.RegionRef region, @NotNull String oldName, @NotNull String newName,
                                @Nullable UUID tenantId, @Nullable UUID actorId) {
    }

    public record RegionRedefined(@Nullable RegionOps.RegionRef region, long oldVolume, long newVolume,
                                  boolean captureRemoved, @Nullable UUID occupantId, @Nullable UUID actorId) {
    }

    public record RegionDeleted(@Nullable RegionOps.RegionRef region) {
    }
}
