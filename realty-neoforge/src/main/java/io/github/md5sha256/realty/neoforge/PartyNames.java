package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import com.mojang.authlib.GameProfile;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.party.PartyType;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.Account;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The one place that turns a {@link Party} into the text shown in messages, info, history and signs.
 * Account names are read from Treasury and cached for 60 seconds, as messages are often built on the
 * server thread.
 */
public final class PartyNames {

    public static final class PartyResolutionException extends RuntimeException {
        public PartyResolutionException(String message) {
            super(message);
        }
    }

    private static final long ACCOUNT_NAME_TTL_NANOS = 60_000_000_000L;

    private record CachedName(@Nullable String name, long expiresAt) {
    }

    private final Map<Integer, CachedName> accountNames = new ConcurrentHashMap<>();

    public void attach(@NotNull MinecraftServer server) {
        // Server is resolved dynamically; kept for API symmetry with the old glue.
    }

    public @NotNull String display(@NotNull Party party) {
        return switch (party) {
            case Party.Personal personal -> playerName(personal.playerUuid());
            case Party.Account account ->
                    accountName(account.accountId()) + " (" + PartyType.of(account.kind()).typeName() + ")";
            case Party.Group group -> group(group.groupName());
        };
    }

    /** The bare name, without the kind suffix. */
    public @NotNull String plainName(@NotNull Party party) {
        return switch (party) {
            case Party.Personal personal -> playerName(personal.playerUuid());
            case Party.Account account -> accountName(account.accountId());
            case Party.Group group -> group.groupName();
        };
    }

    public @NotNull String display(@NotNull UUID playerId) {
        return playerName(playerId);
    }

    public static @NotNull String group(@NotNull String groupName) {
        return groupName + " (" + PartyType.GROUP.typeName() + ")";
    }

    /** An account's name in Treasury, or {@code #<id>} when Treasury no longer knows it or it has none. */
    public @NotNull String accountName(int accountId) {
        long now = System.nanoTime();
        CachedName cached = accountNames.get(accountId);
        if (cached != null && now < cached.expiresAt()) {
            return cached.name() != null && !cached.name().isBlank() ? cached.name() : "#" + accountId;
        }
        String name = lookUpAccountName(accountId);
        accountNames.put(accountId, new CachedName(name, now + ACCOUNT_NAME_TTL_NANOS));
        return name != null && !name.isBlank() ? name : "#" + accountId;
    }

    private static @Nullable String lookUpAccountName(int accountId) {
        TreasuryApi treasury = TreasuryBridge.api();
        if (treasury == null) {
            return null;
        }
        try {
            Account account = treasury.getAccountById(accountId);
            return account != null ? account.getDisplayName() : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public void invalidateAccountName(int accountId) {
        accountNames.remove(accountId);
    }

    public @NotNull String playerName(@NotNull UUID playerId) {
        MinecraftServer current = ServerLifecycleHooks.getCurrentServer();
        if (current != null) {
            ServerPlayer online = current.getPlayerList().getPlayer(playerId);
            if (online != null) {
                return online.getName().getString();
            }
            try {
                var cache = current.getProfileCache();
                if (cache != null) {
                    Optional<GameProfile> profile = cache.get(playerId);
                    if (profile.isPresent() && profile.get().getName() != null) {
                        return profile.get().getName();
                    }
                }
            } catch (RuntimeException ignored) {
                // fall through to the UUID
            }
        }
        return playerId.toString();
    }

    public @Nullable UUID findPlayer(@Nullable String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        MinecraftServer current = ServerLifecycleHooks.getCurrentServer();
        if (current != null) {
            ServerPlayer online = current.getPlayerList().getPlayerByName(name);
            if (online != null) {
                return online.getUUID();
            }
            try {
                var cache = current.getProfileCache();
                if (cache != null) {
                    Optional<GameProfile> profile = cache.get(name);
                    if (profile.isPresent() && profile.get().getId() != null) {
                        return profile.get().getId();
                    }
                }
            } catch (RuntimeException ignored) {
                // fall through
            }
        }
        TreasuryApi api = TreasuryBridge.api();
        if (api != null) {
            try {
                UUID known = api.resolveKnownPlayerUuid(name);
                if (known != null) {
                    return known;
                }
            } catch (RuntimeException ignored) {
                // fall through
            }
        }
        try {
            return UUID.fromString(name);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public @NotNull UUID requirePlayer(@Nullable String name) {
        UUID id = findPlayer(name);
        if (id == null) {
            throw new PartyResolutionException("Unknown player '" + name + "'.");
        }
        return id;
    }

    /**
     * Resolves a party argument (player name, {@code gov:}, {@code bus:}, {@code group:}, {@code #id})
     * through the shared {@link io.github.md5sha256.realty.party.PartyResolver}.
     */
    public @NotNull Party resolveParty(@NotNull String raw, @Nullable io.github.md5sha256.realty.api.RealtyBackend backend) {
        Realty current = Realty.instance();
        var resolver = current == null ? null : current.partyResolver();
        if (resolver == null) {
            throw new PartyResolutionException("Party resolution is not ready yet; try again shortly.");
        }
        String trimmed = raw.trim();
        io.github.md5sha256.realty.party.PartyName name;
        var parsedName = io.github.md5sha256.realty.party.PartyName.parse(trimmed);
        if (parsedName instanceof io.github.md5sha256.realty.party.PartyName actual) {
            name = actual;
        } else if (parsedName instanceof io.github.md5sha256.realty.party.PartyRefusal refusal) {
            throw new PartyResolutionException(refusal.describe());
        } else {
            throw new PartyResolutionException("Invalid party name '" + trimmed + "'.");
        }
        var resolution = resolver.resolve(name, io.github.md5sha256.realty.party.PartyType.ALL, null);
        if (resolution instanceof io.github.md5sha256.realty.party.PartyResolver.Resolution.Resolved resolved) {
            return resolved.party();
        }
        if (resolution instanceof io.github.md5sha256.realty.party.PartyRefusal refusal) {
            throw new PartyResolutionException(refusal.describe());
        }
        throw new PartyResolutionException("Could not resolve party '" + trimmed + "'.");
    }
}
