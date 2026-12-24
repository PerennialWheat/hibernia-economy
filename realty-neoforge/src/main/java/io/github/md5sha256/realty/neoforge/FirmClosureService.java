package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.localisation.MessageKeys;
import io.github.md5sha256.realty.party.FirmStaff;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.Account;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Passes a closed firm's plots to its proprietor. Business pays a disbanded firm's balance to the
 * proprietor and archives its account, so the land follows the money. Ported from Realty's
 * FirmClosure; runs before plot-access syncs and the daily property tax cycle.
 */
public final class FirmClosureService {

    private record Closed(Party.Account account, Party.Personal proprietor) {
    }

    private final Realty realty;
    private final Map<Integer, String> warned = new HashMap<>();
    private CompletableFuture<Void> running;

    public FirmClosureService(@NotNull Realty realty) {
        this.realty = realty;
    }

    /** Finds closed firms and passes on their plots; repeating is safe. */
    public synchronized CompletableFuture<Void> passOn() {
        if (running != null) {
            return running;
        }
        RealtyBackend backend = realty.backend();
        if (backend == null) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> started = CompletableFuture.supplyAsync(this::closedFirms, realty.executors().dbExec())
                .thenCompose(closed -> each(closed, this::passOn));
        running = started;
        started.whenComplete((ignored, failure) -> {
            synchronized (this) {
                running = null;
            }
        });
        return started;
    }

    private List<Closed> closedFirms() {
        RealtyBackend backend = realty.backend();
        List<Closed> closed = new ArrayList<>();
        if (backend == null || realty.treasury() == null) {
            return closed;
        }
        for (Party.Account account : backend.listBusinessAccountsInUse()) {
            try {
                successor(account.accountId()).ifPresent(owner -> closed.add(new Closed(account, new Party.Personal(owner))));
            } catch (RuntimeException failure) {
                realty.logger().log(Level.WARNING, "Could not tell whether the firm of account #" + account.accountId()
                        + " has closed; it will be tried again", failure);
            }
        }
        return closed;
    }

    private Optional<UUID> successor(int accountId) {
        TreasuryApi treasury = realty.treasury();
        if (treasury == null) {
            return Optional.empty();
        }
        Account account = treasury.getAccountById(accountId);
        if (account == null || !account.isArchived()) {
            warned.remove(accountId);
            return Optional.empty();
        }
        return switch (realty.firmStaff().forAccount(accountId)) {
            case FirmStaff.Result.NoFirm ignored when account.getOwnerUuid() != null ->
                    Optional.of(account.getOwnerUuid());
            case FirmStaff.Result.NoFirm ignored ->
                    stays(accountId, "its firm has closed, but Treasury names no owner");
            case FirmStaff.Result.Staff firm when firm.disbanded() -> stays(accountId,
                    "firm #" + firm.firmId() + " was disbanded, but the account is still linked to it; run the disband again");
            case FirmStaff.Result.Staff firm -> stays(accountId,
                    "account #" + accountId + " is archived, but firm #" + firm.firmId() + " is open");
            case FirmStaff.Result.Unavailable ignored -> Optional.empty();
        };
    }

    private Optional<UUID> stays(int accountId, String why) {
        if (!why.equals(warned.put(accountId, why))) {
            realty.logger().warning("The plots of account #" + accountId + " stay with it: " + why + ".");
        }
        return Optional.empty();
    }

    private CompletableFuture<Void> passOn(Closed firm) {
        RealtyBackend backend = realty.backend();
        if (backend == null) {
            return CompletableFuture.completedFuture(null);
        }
        Set<String> received = new HashSet<>();
        return CompletableFuture.supplyAsync(() -> backend.regionsNaming(firm.account()), realty.executors().dbExec())
                .thenCompose(regions -> each(regions, region -> passOn(firm, region, received)))
                .thenRunAsync(() -> {
                    backend.succeedPartyElsewhere(firm.account(), firm.proprietor());
                    if (!received.isEmpty()) {
                        tell(firm, received);
                    }
                }, realty.executors().dbExec())
                .exceptionally(failure -> {
                    realty.logger().log(Level.WARNING, "Could not pass on everything of the closed account #"
                            + firm.account().accountId() + "; it will be tried again", failure);
                    return null;
                });
    }

    private CompletableFuture<Void> passOn(Closed firm, RealtyBackend.RegionRef named, Set<String> received) {
        RealtyBackend backend = realty.backend();
        if (backend == null) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.supplyAsync(() -> backend.succeedParty(named.regionId(), named.worldId(),
                        firm.account(), firm.proprietor()), realty.executors().dbExec())
                .thenComposeAsync(passed -> {
                    if (passed.title() || passed.landlord()) {
                        received.add(named.regionId());
                    }
                    if (!(passed.title() || passed.landlord() || passed.authority())) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return CompletableFuture.runAsync(() -> {
                        if (passed.title()) {
                            ServerLevel level = realty.currentServer() == null ? null
                                    : RegionOps.levelForWorldId(realty.currentServer(), named.worldId());
                            if (level != null && RegionOps.worldGuardAvailable()) {
                                try {
                                    WorldGuardBridge.setOwners(level, named.regionId(),
                                            Set.of(firm.proprietor().playerUuid()), Set.of());
                                } catch (Throwable failure) {
                                    realty.logger().log(Level.WARNING, "Could not update WorldGuard owners for '"
                                            + named.regionId() + "' after a firm closed", failure);
                                }
                            }
                        }
                    }, realty.mainThread()).thenRun(() -> realty.profiles().redrawRegion(named.regionId(), named.worldId()));
                })
                .exceptionally(failure -> {
                    realty.logger().log(Level.WARNING, "Could not pass on region " + named.regionId()
                            + " of the closed account #" + firm.account().accountId() + "; it will be tried again", failure);
                    return null;
                });
    }

    private void tell(Closed firm, Set<String> received) {
        String name = realty.partyNames().accountName(firm.account().accountId());
        UUID proprietor = firm.proprietor().playerUuid();
        realty.logger().info(name + " (account #" + firm.account().accountId() + ") has closed. Passed to its proprietor "
                + proprietor + ": " + String.join(", ", received.stream().sorted().toList()));
        realty.mainThread().execute(() -> realty.notifications().toParty(firm.proprietor(), null,
                MessageKeys.NOTIFICATION_FIRM_CLOSED,
                realty.messages().messageFor(MessageKeys.NOTIFICATION_FIRM_CLOSED,
                        Placeholder.unparsed("firm", name),
                        Placeholder.unparsed("count", String.valueOf(received.size())))));
    }

    private static <T> CompletableFuture<Void> each(List<T> items, java.util.function.Function<T, CompletableFuture<Void>> work) {
        CompletableFuture<Void> done = CompletableFuture.completedFuture(null);
        for (T item : items) {
            done = done.thenCompose(ignored -> work.apply(item));
        }
        return done;
    }
}
