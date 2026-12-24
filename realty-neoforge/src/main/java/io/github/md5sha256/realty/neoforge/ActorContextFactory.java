package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.ActorContext;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.database.entity.FreeholdContractEntity;
import io.github.md5sha256.realty.database.entity.LeaseholdContractEntity;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.AccountMember;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Builds {@link ActorContext}s from Treasury account membership. A player always manages and
 * reassigns themself. An account is managed and reassigned by its authorizers, and also managed
 * (not reassigned) by its members. Groups are reassigned by the authorizers of their account.
 */
public final class ActorContextFactory {

    private ActorContextFactory() {
    }

    public static @NotNull ActorContext forPlayer(@NotNull UUID playerId, boolean bypass,
                                                  @NotNull Collection<Party> candidates) {
        Realty current = Realty.instance();
        if (current != null && current.actors() != null) {
            return current.actors().of(playerId, bypass, candidates);
        }
        TreasuryApi treasury = TreasuryBridge.api();
        Set<Party> manages = new HashSet<>();
        Set<Party> reassigns = new HashSet<>();
        for (Party candidate : new LinkedHashSet<>(candidates)) {
            switch (candidate) {
                case Party.Personal personal -> {
                    // Player themself is added by ActorContext.
                }
                case Party.Account account -> {
                    if (treasury == null) {
                        continue;
                    }
                    try {
                        if (contains(treasury.getAuthorizers(account.accountId()), playerId)) {
                            manages.add(account);
                            reassigns.add(account);
                        } else if (contains(treasury.getMembers(account.accountId()), playerId)) {
                            manages.add(account);
                        }
                    } catch (RuntimeException ignored) {
                        // Treasury lookup failed; treat as not managed.
                    }
                }
                case Party.Group group -> {
                    if (treasury == null) {
                        continue;
                    }
                    try {
                        if (contains(treasury.getAuthorizers(group.accountId()), playerId)) {
                            manages.add(group);
                            reassigns.add(group);
                        }
                    } catch (RuntimeException ignored) {
                        // Treasury lookup failed; treat as not managed.
                    }
                }
            }
        }
        return new ActorContext(playerId, manages, reassigns, bypass);
    }

    public static @NotNull ActorContext forPlayer(@NotNull ServerPlayer player, boolean bypass,
                                                  @NotNull Collection<Party> candidates) {
        return forPlayer(player.getUUID(), bypass, candidates);
    }

    /** Candidates: the region's landlord and authority, plus any extra parties. */
    public static @NotNull ActorContext forRegion(@NotNull UUID playerId, boolean bypass,
                                                  @NotNull RealtyBackend backend,
                                                  @NotNull String regionId, @NotNull UUID worldId,
                                                  @NotNull Party... extra) {
        Realty current = Realty.instance();
        if (current != null && current.actors() != null) {
            LeaseholdContractEntity lease = null;
            FreeholdContractEntity freehold = null;
            try {
                lease = backend.getLeaseholdContract(regionId, worldId);
                freehold = backend.getFreeholdContract(regionId, worldId);
            } catch (RuntimeException ignored) {
                // Region may not be registered; the extra candidates still apply.
            }
            return current.actors().forContracts(playerId, bypass, freehold, lease, extra);
        }
        List<Party> candidates = new ArrayList<>();
        try {
            LeaseholdContractEntity lease = backend.getLeaseholdContract(regionId, worldId);
            if (lease != null) {
                candidates.add(lease.landlord());
            }
            FreeholdContractEntity freehold = backend.getFreeholdContract(regionId, worldId);
            if (freehold != null) {
                candidates.add(freehold.authority());
                freehold.titleHolder().ifPresent(candidates::add);
            }
        } catch (RuntimeException ignored) {
            // Region may not be registered; the extra candidates still apply.
        }
        for (Party party : extra) {
            candidates.add(party);
        }
        return forPlayer(playerId, bypass, candidates);
    }

    public static @NotNull ActorContext forRegion(@NotNull ServerPlayer player, boolean bypass,
                                                  @NotNull RealtyBackend backend,
                                                  @NotNull String regionId, @NotNull UUID worldId,
                                                  @NotNull Party... extra) {
        return forRegion(player.getUUID(), bypass, backend, regionId, worldId, extra);
    }

    private static boolean contains(@Nullable List<AccountMember> rows, @NotNull UUID playerId) {
        if (rows == null) {
            return false;
        }
        for (AccountMember row : rows) {
            if (playerId.equals(row.getMemberUuid())) {
                return true;
            }
        }
        return false;
    }
}
