package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.CurrencyFormatter;
import io.github.md5sha256.realty.api.DateTimeFormatters;
import io.github.md5sha256.realty.api.LeaseholdRoles;
import io.github.md5sha256.realty.api.Money;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.event.RealtyEvents;
import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.localisation.MessageKeys;
import io.github.md5sha256.realty.settings.AccountManagers;
import io.github.md5sha256.realty.util.RepeatLimit;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.AccountMember;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.logging.Level;

/**
 * Delivers counterparty notifications in response to Realty's lifecycle events, and expands a
 * contract party into the players a notice should reach. On Paper this is the notification module
 * (chat adapter / player-notifications); on NeoForge online players receive the message directly.
 */
public final class NotificationService {

    private static final int OFFER_NOTICE_LIMIT = 6;
    private static final Duration OFFER_NOTICE_WINDOW = Duration.ofMinutes(10);

    private record Deal(@NotNull Party offerer, @NotNull Party titleHolder) {
    }

    private final Realty realty;
    private final MessageContainer messages;
    private final PartyNames names;
    private final Executor dbExec;
    private final OfflineNotificationStore offline;
    private final RepeatLimit<Deal> offerNotices = new RepeatLimit<>(Clock.systemUTC(), OFFER_NOTICE_WINDOW,
            OFFER_NOTICE_LIMIT);

    public NotificationService(@NotNull Realty realty) {
        this.realty = realty;
        this.messages = realty.messages();
        this.names = realty.partyNames();
        this.dbExec = realty.executors().dbExec();
        this.offline = new OfflineNotificationStore(
                realty.configDir().resolve("pending-notifications.json"), realty.logger(), this.dbExec);
        register();
    }

    // --- Recipient expansion ---

    /** Turns a contract party into the players a notice about it should reach. Does blocking I/O. */
    public @NotNull List<UUID> expand(@NotNull Party party) {
        Set<UUID> recipients = new LinkedHashSet<>();
        switch (party) {
            case Party.Personal personal -> recipients.add(personal.playerUuid());
            case Party.Account account -> addAccountPeople(recipients, account.accountId());
            case Party.Group group -> addGroupMembers(recipients, group.groupName());
        }
        return List.copyOf(recipients);
    }

    private void addAccountPeople(Set<UUID> recipients, int accountId) {
        TreasuryApi treasury = realty.treasury();
        if (treasury == null) {
            return;
        }
        try {
            addAll(recipients, treasury.getAuthorizers(accountId));
            if (realty.config().settings().accountManagers() == AccountManagers.MEMBERS) {
                addAll(recipients, treasury.getMembers(accountId));
            }
        } catch (RuntimeException failure) {
            realty.logger().log(Level.FINE, "Could not expand account #" + accountId + " for a notice", failure);
        }
    }

    private static void addGroupMembers(Set<UUID> recipients, String groupName) {
        MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (LuckPermsBridge.playerInGroup(player.getUUID(), groupName)) {
                    recipients.add(player.getUUID());
                }
            }
        }
        // Include offline members too: their notice is kept in the offline inbox until login.
        recipients.addAll(LuckPermsBridge.groupMembers(groupName));
    }

    private static void addAll(Set<UUID> recipients, List<AccountMember> rows) {
        if (rows == null) {
            return;
        }
        for (AccountMember row : rows) {
            recipients.add(row.getMemberUuid());
        }
    }

    // --- Sending ---

    private void deliver(List<UUID> targets, @Nullable RegionOps.RegionRef region, String key, Component message) {
        if (targets.isEmpty()) {
            return;
        }
        realty.events().fire(new RealtyEvents.Notification(List.copyOf(targets), key, message, region));
    }

    /** Sends the notice to the people behind {@code party}, on the database executor when expansion needs it. */
    public void toParty(@Nullable Party party, @Nullable RegionOps.RegionRef region, @NotNull String key,
                        @NotNull Component message) {
        switch (party) {
            case null -> {
            }
            case Party.Personal personal -> deliver(List.of(personal.playerUuid()), region, key, message);
            case Party.Account ignoredAccount -> dbExec.execute(() -> {
                List<UUID> people = expand(party);
                deliver(people, region, key, addressed(party, message));
            });
            case Party.Group ignoredGroup -> dbExec.execute(() -> {
                List<UUID> people = expand(party);
                deliver(people, region, key, addressed(party, message));
            });
        }
    }

    /** As {@link #toParty}, for a message that names {@code named} as {@code <player>}. */
    public void toPartyNamed(@Nullable Party party, @Nullable RegionOps.RegionRef region, @NotNull String key,
                             @NotNull Party named, @NotNull TagResolver... placeholders) {
        if (named instanceof Party.Account) {
            dbExec.execute(() -> toParty(party, region, key,
                    messages.messageFor(key, merge(placeholders, Placeholder.unparsed("player", names.display(named))))));
        } else {
            toParty(party, region, key,
                    messages.messageFor(key, merge(placeholders, Placeholder.unparsed("player", names.display(named)))));
        }
    }

    private static TagResolver[] merge(TagResolver[] first, TagResolver extra) {
        TagResolver[] all = new TagResolver[first.length + 1];
        System.arraycopy(first, 0, all, 0, first.length);
        all[first.length] = extra;
        return all;
    }

    private Component addressed(Party party, Component message) {
        return party instanceof Party.Personal ? message : messages.messageFor(MessageKeys.PARTY_NOTICE,
                Placeholder.component("notice", message), Placeholder.unparsed("party", names.display(party)));
    }

    /** Tells each buyer, bidder or offerer: the people who act for the party, and the player who placed it. */
    public void toPlaced(List<RealtyBackend.Placed> placed, @Nullable RegionOps.RegionRef region, String key,
                         Component message) {
        if (placed.stream().allMatch(each -> each.party() instanceof Party.Personal)) {
            tellEach(placed, region, key, message);
        } else {
            dbExec.execute(() -> tellEach(placed, region, key, message));
        }
    }

    private void tellEach(List<RealtyBackend.Placed> placed, @Nullable RegionOps.RegionRef region, String key,
                          Component message) {
        Set<UUID> told = new HashSet<>();
        for (RealtyBackend.Placed each : placed) {
            Set<UUID> people = new LinkedHashSet<>();
            people.add(each.placedBy());
            people.addAll(expand(each.party()));
            people.removeIf(person -> !told.add(person));
            if (!people.isEmpty()) {
                deliver(new ArrayList<>(people), region, key, addressed(each.party(), message));
            }
        }
    }

    public void notifyParty(@Nullable Party party, @Nullable RegionOps.RegionRef region, String key,
                            TagResolver... placeholders) {
        toParty(party, region, key, messages.messageFor(key, placeholders));
    }

    private void notifyBuyer(Party buyer, UUID placedBy, @Nullable RegionOps.RegionRef region, String key,
                             TagResolver... placeholders) {
        toPlaced(List.of(new RealtyBackend.Placed(buyer, placedBy)), region, key,
                messages.messageFor(key, placeholders));
    }

    private boolean isRepeated(Party offerer, @Nullable Party titleHolder) {
        return titleHolder != null && !(titleHolder instanceof Party.Personal)
                && !this.offerNotices.allow(new Deal(offerer, titleHolder));
    }

    // --- Lifecycle wiring ---

    private void register() {
        RealtyEvents events = realty.events();
        events.on(RealtyEvents.Notification.class, this::deliverNotification);
        events.on(RealtyEvents.RegionBought.class, this::onRegionBought);
        events.on(RealtyEvents.OwnershipTransferred.class, this::onOwnershipTransferred);
        events.on(RealtyEvents.SaleProceedsPaid.class, this::onSaleProceedsPaid);
        events.on(RealtyEvents.RefundPaid.class, this::onRefundPaid);
        events.on(RealtyEvents.FeePaid.class, this::onFeePaid);
        events.on(RealtyEvents.AuctionBidPlaced.class, this::onAuctionBidPlaced);
        events.on(RealtyEvents.AuctionCancelled.class, this::onAuctionCancelled);
        events.on(RealtyEvents.AuctionPaymentExpired.class, this::onAuctionPaymentExpired);
        events.on(RealtyEvents.OfferPaymentExpired.class, this::onOfferPaymentExpired);
        events.on(RealtyEvents.OfferPlaced.class, this::onOfferPlaced);
        events.on(RealtyEvents.OfferWithdrawn.class, this::onOfferWithdrawn);
        events.on(RealtyEvents.OfferAccepted.class, this::onOfferAccepted);
        events.on(RealtyEvents.OfferRejected.class, this::onOfferRejected);
        events.on(RealtyEvents.RegionRented.class, this::onRegionRented);
        events.on(RealtyEvents.RegionUnrented.class, this::onRegionUnrented);
        events.on(RealtyEvents.LeaseExpired.class, this::onLeaseExpired);
        events.on(RealtyEvents.LeaseModificationProposed.class, this::onModificationProposed);
        events.on(RealtyEvents.LeaseModificationResolved.class, this::onModificationResolved);
        events.on(RealtyEvents.ScheduledSubregionDeleted.class, this::onScheduledSubregionDeleted);
        events.on(RealtyEvents.LeaseTerminationScheduled.class, this::onTerminationScheduled);
        events.on(RealtyEvents.LeaseTerminationCancelled.class, this::onTerminationCancelled);
        events.on(RealtyEvents.LeaseTerminated.class, this::onLeaseTerminated);
        events.on(RealtyEvents.RegionRenamed.class, this::onRegionRenamed);
        events.on(RealtyEvents.RegionRedefined.class, this::onRegionRedefined);
    }

    private void deliverNotification(RealtyEvents.Notification event) {
        realty.mainThread().execute(() -> {
            MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            for (UUID target : event.targets()) {
                ServerPlayer player = server == null ? null : server.getPlayerList().getPlayer(target);
                if (player != null) {
                    AdventureSupport.send(player, event.message());
                } else {
                    offline.enqueue(target, event.message());
                }
            }
        });
    }

    /** Sends and clears notices queued while the player was offline. Main thread. */
    public void deliverPending(@NotNull ServerPlayer player) {
        List<Component> waiting = offline.drain(player.getUUID());
        for (Component message : waiting) {
            AdventureSupport.send(player, message);
        }
    }

    /** Re-reads the offline notification file (module reload). */
    public void reloadOffline() {
        offline.reload();
    }

    /** Writes any queued offline notices before shutdown. */
    public void flushOffline() {
        offline.flush();
    }

    /** Number of notices waiting for a player, exposed for diagnostics. */
    public int pendingCount(@NotNull UUID playerId) {
        return offline.count(playerId);
    }

    private void onRegionBought(RealtyEvents.RegionBought event) {
        toPartyNamed(event.previousTitleHolder(), event.region(), MessageKeys.NOTIFICATION_REGION_BOUGHT,
                event.newTitleHolder(),
                Placeholder.unparsed("price", CurrencyFormatter.format(event.price())),
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()));
    }

    private void onOwnershipTransferred(RealtyEvents.OwnershipTransferred event) {
        toPartyNamed(event.previousTitleHolder(), event.region(), MessageKeys.NOTIFICATION_OWNERSHIP_TRANSFERRED,
                event.newTitleHolder(),
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()));
    }

    private void onSaleProceedsPaid(RealtyEvents.SaleProceedsPaid event) {
        if (Money.cents(event.amount()) <= 0) {
            return;
        }
        boolean sellerPaidFees = !Money.atLeast(event.amount(), event.salePrice());
        notifyParty(event.seller(), null,
                sellerPaidFees ? MessageKeys.NOTIFICATION_SALE_PROCEEDS : MessageKeys.NOTIFICATION_SALE_PROCEEDS_NO_FEES,
                Placeholder.unparsed("region", event.regionId()),
                Placeholder.unparsed("price", CurrencyFormatter.format(event.salePrice())),
                Placeholder.unparsed("received", CurrencyFormatter.format(event.amount())));
    }

    private void onRefundPaid(RealtyEvents.RefundPaid event) {
        if (!event.retry()) {
            return;
        }
        notifyBuyer(event.buyer(), event.placedBy(), null, MessageKeys.NOTIFICATION_REFUND_PAID,
                Placeholder.unparsed("region", event.regionId()),
                Placeholder.unparsed("amount", CurrencyFormatter.format(event.amount())));
    }

    private void onFeePaid(RealtyEvents.FeePaid event) {
        notifyParty(event.recipient(), null, MessageKeys.NOTIFICATION_SALE_PAYOUT,
                Placeholder.unparsed("amount", CurrencyFormatter.format(event.amount())),
                Placeholder.unparsed("source", event.source()),
                Placeholder.unparsed("region", event.regionId()));
    }

    private void onAuctionBidPlaced(RealtyEvents.AuctionBidPlaced event) {
        if (event.previousBidder() != null) {
            RealtyBackend.Placed outbid = event.previousBidder();
            notifyBuyer(outbid.party(), outbid.placedBy(), event.region(), MessageKeys.NOTIFICATION_OUTBID,
                    Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()),
                    Placeholder.unparsed("amount", CurrencyFormatter.format(event.bidAmount())));
        }
    }

    private void onAuctionCancelled(RealtyEvents.AuctionCancelled event) {
        String regionId = event.region() == null ? "" : event.region().id();
        toPlaced(event.bidders(), event.region(), MessageKeys.NOTIFICATION_AUCTION_CANCELLED,
                messages.messageFor(MessageKeys.NOTIFICATION_AUCTION_CANCELLED,
                        Placeholder.unparsed("region", regionId)));
    }

    private void onAuctionPaymentExpired(RealtyEvents.AuctionPaymentExpired event) {
        String key = expiryKey(event.refundPaid(), event.refundAmount(), event.oldRules(),
                MessageKeys.NOTIFICATION_BID_PAYMENT_EXPIRED_REFUNDED,
                MessageKeys.NOTIFICATION_BID_REFUND_PENDING,
                MessageKeys.NOTIFICATION_BID_PAYMENT_EXPIRED_NOTHING_PAID,
                MessageKeys.NOTIFICATION_BID_PAYMENT_EXPIRED_OLD_RULES);
        notifyBuyer(event.bidder().party(), event.bidder().placedBy(), event.region(), key,
                Placeholder.unparsed("region", event.regionId()),
                Placeholder.unparsed("amount", CurrencyFormatter.format(event.refundAmount())));
    }

    private void onOfferPaymentExpired(RealtyEvents.OfferPaymentExpired event) {
        String key = expiryKey(event.refundPaid(), event.refundAmount(), event.oldRules(),
                MessageKeys.NOTIFICATION_OFFER_PAYMENT_EXPIRED_REFUNDED,
                MessageKeys.NOTIFICATION_OFFER_REFUND_PENDING,
                MessageKeys.NOTIFICATION_OFFER_PAYMENT_EXPIRED_NOTHING_PAID,
                MessageKeys.NOTIFICATION_OFFER_PAYMENT_EXPIRED_OLD_RULES);
        notifyBuyer(event.offerer().party(), event.offerer().placedBy(), event.region(), key,
                Placeholder.unparsed("region", event.regionId()),
                Placeholder.unparsed("amount", CurrencyFormatter.format(event.refundAmount())));
    }

    private static String expiryKey(boolean refundPaid, double refundAmount, boolean oldRules, String refunded,
                                    String pending, String nothingPaid, String oldRulesKey) {
        if (refundPaid) {
            return refunded;
        }
        if (refundAmount > 0) {
            return pending;
        }
        return oldRules ? oldRulesKey : nothingPaid;
    }

    private void onOfferPlaced(RealtyEvents.OfferPlaced event) {
        if (isRepeated(event.offerer(), event.titleHolder())) {
            return;
        }
        toPartyNamed(event.titleHolder(), event.region(), MessageKeys.NOTIFICATION_OFFER_PLACED, event.offerer(),
                Placeholder.unparsed("price", CurrencyFormatter.format(event.price())),
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()));
    }

    private void onOfferWithdrawn(RealtyEvents.OfferWithdrawn event) {
        if (isRepeated(event.offerer(), event.titleHolder())) {
            return;
        }
        toPartyNamed(event.titleHolder(), event.region(), MessageKeys.NOTIFICATION_OFFER_WITHDRAWN, event.offerer(),
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()));
    }

    private void onOfferAccepted(RealtyEvents.OfferAccepted event) {
        notifyBuyer(event.offerer().party(), event.offerer().placedBy(), event.region(),
                MessageKeys.NOTIFICATION_OFFER_ACCEPTED,
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()),
                Placeholder.unparsed("total", CurrencyFormatter.format(event.totalDue())),
                Placeholder.unparsed("price", CurrencyFormatter.format(event.price())),
                Deadlines.placeholder(messages, realty.config().settings().dateFormat(), event.paymentDeadline()));
    }

    private void onOfferRejected(RealtyEvents.OfferRejected event) {
        notifyBuyer(event.offerer().party(), event.offerer().placedBy(), event.region(),
                MessageKeys.NOTIFICATION_OFFER_REJECTED,
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()));
    }

    private void onRegionRented(RealtyEvents.RegionRented event) {
        toPartyNamed(event.landlord(), event.region(), MessageKeys.NOTIFICATION_REGION_RENTED, event.tenant(),
                Placeholder.unparsed("price", CurrencyFormatter.format(event.price())),
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()));
    }

    private void onRegionUnrented(RealtyEvents.RegionUnrented event) {
        toPartyNamed(event.landlord(), event.region(), MessageKeys.NOTIFICATION_REGION_UNRENTED, event.tenant(),
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()),
                Placeholder.unparsed("refund", CurrencyFormatter.format(event.refund())));
    }

    private void onLeaseExpired(RealtyEvents.LeaseExpired event) {
        notifyParty(event.tenant(), null, MessageKeys.NOTIFICATION_LEASEHOLD_EXPIRED,
                Placeholder.unparsed("region", event.regionId()));
        notifyParty(event.landlord(), null, MessageKeys.NOTIFICATION_LEASEHOLD_EXPIRED_LANDLORD,
                Placeholder.unparsed("region", event.regionId()));
    }

    private void onModificationProposed(RealtyEvents.LeaseModificationProposed event) {
        String regionId = event.region() == null ? "" : event.region().id();
        if (LeaseholdRoles.LANDLORD.equals(event.proposerRole())) {
            if (event.tenantId() != null) {
                notifyParty(Party.personal(event.tenantId()), event.region(),
                        MessageKeys.NOTIFICATION_MODIFY_PROPOSED_LANDLORD,
                        Placeholder.unparsed("region", regionId));
            }
        } else {
            String player = event.proposerId() == null ? "" : names.display(event.proposerId());
            notifyParty(event.landlord(), event.region(), MessageKeys.NOTIFICATION_MODIFY_PROPOSED_TENANT,
                    Placeholder.unparsed("player", player),
                    Placeholder.unparsed("region", regionId));
        }
    }

    private void onModificationResolved(RealtyEvents.LeaseModificationResolved event) {
        Party tenant = event.tenantId() == null ? null : Party.personal(event.tenantId());
        String regionId = event.region() == null ? "" : event.region().id();
        switch (event.resolution()) {
            case "ACCEPTED" -> notifyParty(tenant, event.region(), MessageKeys.NOTIFICATION_MODIFY_ACCEPTED,
                    Placeholder.unparsed("region", regionId));
            case "REJECTED" -> notifyParty(tenant, event.region(), MessageKeys.NOTIFICATION_MODIFY_REJECTED,
                    Placeholder.unparsed("region", regionId));
            case "WITHDRAWN" -> notifyParty(
                    LeaseholdRoles.LANDLORD.equals(event.proposerRole()) ? tenant : event.landlord(),
                    event.region(), MessageKeys.NOTIFICATION_MODIFY_WITHDRAWN,
                    Placeholder.unparsed("region", regionId));
            default -> {
            }
        }
    }

    private void onScheduledSubregionDeleted(RealtyEvents.ScheduledSubregionDeleted event) {
        notifyParty(event.landlord(), null, MessageKeys.NOTIFICATION_SUBREGION_DELETED,
                Placeholder.unparsed("region", event.regionId()));
    }

    private void onTerminationScheduled(RealtyEvents.LeaseTerminationScheduled event) {
        String regionId = event.region() == null ? "" : event.region().id();
        String date = event.effectiveDate().format(DateTimeFormatters.DATE_TIME);
        if (LeaseholdRoles.LANDLORD.equals(event.terminatedByRole())) {
            if (event.tenantId() != null) {
                notifyParty(Party.personal(event.tenantId()), event.region(),
                        MessageKeys.NOTIFICATION_TERMINATION_SCHEDULED_TENANT,
                        Placeholder.unparsed("region", regionId), Placeholder.unparsed("date", date));
            }
        } else {
            notifyParty(event.landlord(), event.region(), MessageKeys.NOTIFICATION_TERMINATION_SCHEDULED_LANDLORD,
                    Placeholder.unparsed("region", regionId), Placeholder.unparsed("date", date));
        }
    }

    private void onTerminationCancelled(RealtyEvents.LeaseTerminationCancelled event) {
        String regionId = event.region() == null ? "" : event.region().id();
        Party other = LeaseholdRoles.LANDLORD.equals(event.terminatedByRole())
                ? (event.tenantId() == null ? null : Party.personal(event.tenantId())) : event.landlord();
        notifyParty(other, event.region(), MessageKeys.NOTIFICATION_TERMINATION_CANCELLED,
                Placeholder.unparsed("region", regionId));
    }

    private void onLeaseTerminated(RealtyEvents.LeaseTerminated event) {
        notifyParty(event.tenant(), null, MessageKeys.NOTIFICATION_LEASEHOLD_TERMINATED_TENANT,
                Placeholder.unparsed("region", event.regionId()),
                Placeholder.unparsed("refund", CurrencyFormatter.format(event.refund())));
        notifyParty(event.landlord(), null, MessageKeys.NOTIFICATION_LEASEHOLD_TERMINATED_LANDLORD,
                Placeholder.unparsed("region", event.regionId()));
    }

    private void onRegionRedefined(RealtyEvents.RegionRedefined event) {
        if (event.occupantId() == null || event.occupantId().equals(event.actorId())) {
            return;
        }
        notifyParty(Party.personal(event.occupantId()), event.region(), MessageKeys.NOTIFICATION_REGION_REDEFINED,
                Placeholder.unparsed("region", event.region() == null ? "" : event.region().id()));
    }

    private void onRegionRenamed(RealtyEvents.RegionRenamed event) {
        if (event.tenantId() == null || event.tenantId().equals(event.actorId())) {
            return;
        }
        notifyParty(Party.personal(event.tenantId()), event.region(), MessageKeys.NOTIFICATION_REGION_RENAMED,
                Placeholder.unparsed("region", event.newName()),
                Placeholder.unparsed("old-name", event.oldName()));
    }
}
