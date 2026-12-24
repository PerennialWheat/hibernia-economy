package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.api.ActorContext;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.database.entity.FreeholdContractEntity;
import io.github.md5sha256.realty.database.entity.LeaseholdContractEntity;
import io.github.md5sha256.realty.settings.AccountManagers;
import io.github.md5sha256.realty.settings.Settings;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.AccountMember;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Builds the {@link ActorContext} a command passes to the backend: which of a given list of parties
 * the player may act for, and which they may hand to another party.
 *
 * <p>Treasury cannot list the accounts a player belongs to, so each candidate party is tested on its
 * own. An account is managed by its authorizers, and by its members too when {@code account-managers}
 * is {@code members}; only its authorizers may reassign it. A group is managed by the players
 * LuckPerms places in it, and reassigned by the authorizers of the group's account.</p>
 */
public final class ActorContexts {

    private final Supplier<@Nullable TreasuryApi> treasury;
    private final Supplier<Settings> settings;
    private final RealtyBackend backend;

    public ActorContexts(@NotNull Supplier<@Nullable TreasuryApi> treasury, @NotNull Supplier<Settings> settings,
                         @NotNull RealtyBackend backend) {
        this.treasury = treasury;
        this.settings = settings;
        this.backend = backend;
    }

    /** Tests each candidate. Does blocking I/O: call it on the database executor. */
    public @NotNull ActorContext of(@NotNull UUID playerId, boolean bypass, @NotNull Collection<Party> candidates) {
        AccountManagers accountManagers = this.settings.get().accountManagers();
        TreasuryApi api = this.treasury.get();
        Set<Party> manages = new HashSet<>();
        Set<Party> reassigns = new HashSet<>();
        for (Party candidate : new LinkedHashSet<>(candidates)) {
            switch (candidate) {
                case Party.Personal ignored -> {
                    // The player is added by ActorContext itself; another player is never managed.
                }
                case Party.Account account -> {
                    if (api == null) {
                        continue;
                    }
                    try {
                        if (isAuthorizer(api, account.accountId(), playerId)) {
                            manages.add(account);
                            reassigns.add(account);
                        } else if (accountManagers == AccountManagers.MEMBERS
                                && contains(api.getMembers(account.accountId()), playerId)) {
                            manages.add(account);
                        }
                    } catch (RuntimeException ignored) {
                        // Treasury lookup failed; treat as not managed.
                    }
                }
                case Party.Group group -> {
                    if (LuckPermsBridge.playerInGroup(playerId, group.groupName())) {
                        manages.add(group);
                    }
                    if (api != null) {
                        try {
                            if (isAuthorizer(api, group.accountId(), playerId)) {
                                reassigns.add(group);
                            }
                        } catch (RuntimeException ignored) {
                            // Treasury lookup failed; treat as not reassignable.
                        }
                    }
                }
            }
        }
        return new ActorContext(playerId, manages, reassigns, bypass);
    }

    /** Candidates: the landlord, the authority and the titleholder of the region, plus {@code extra}. */
    public @NotNull ActorContext forRegion(@NotNull UUID playerId, boolean bypass, @NotNull RegionOps.RegionRef region,
                                           @NotNull Party... extra) {
        String regionId = region.id();
        UUID worldId = region.worldId();
        return forContracts(playerId, bypass, this.backend.getFreeholdContract(regionId, worldId),
                this.backend.getLeaseholdContract(regionId, worldId), extra);
    }

    public @NotNull ActorContext forContracts(@NotNull UUID playerId, boolean bypass,
                                              @Nullable FreeholdContractEntity freehold,
                                              @Nullable LeaseholdContractEntity lease, @NotNull Party... extra) {
        List<Party> candidates = new ArrayList<>();
        if (lease != null) {
            candidates.add(lease.landlord());
        }
        if (freehold != null) {
            candidates.add(freehold.authority());
            freehold.titleHolder().ifPresent(candidates::add);
        }
        for (Party party : extra) {
            candidates.add(party);
        }
        return of(playerId, bypass, candidates);
    }

    /** Candidates: every non-player party in the Party table. */
    public @NotNull ActorContext forEveryParty(@NotNull UUID playerId) {
        return of(playerId, false, this.backend.listNonPlayerParties());
    }

    private static boolean isAuthorizer(@NotNull TreasuryApi treasury, int accountId, @NotNull UUID playerId) {
        return contains(treasury.getAuthorizers(accountId), playerId);
    }

    private static boolean contains(@NotNull List<AccountMember> rows, @NotNull UUID playerId) {
        for (AccountMember row : rows) {
            if (playerId.equals(row.getMemberUuid())) {
                return true;
            }
        }
        return false;
    }
}
