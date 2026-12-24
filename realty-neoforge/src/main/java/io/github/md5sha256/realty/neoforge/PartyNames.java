package io.github.md5sha256.realty.neoforge;

import com.mojang.authlib.GameProfile;
import io.github.md5sha256.realty.api.AccountKind;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.party.AccountProblem;
import io.github.md5sha256.realty.party.TreasuryAccountKinds;
import io.paradaux.business.model.Firm;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.Account;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves party names for display and parses party arguments typed into commands.
 * Display names come from online players / the server profile cache, Treasury account names,
 * Business firm names and group names.
 */
public final class PartyNames {

    public static final class PartyResolutionException extends RuntimeException {
        public PartyResolutionException(String message) {
            super(message);
        }
    }

    private volatile @Nullable MinecraftServer server;
    private volatile @Nullable RealtyBackend backend;

    public void attach(@NotNull MinecraftServer server, @NotNull RealtyBackend backend) {
        this.server = server;
        this.backend = backend;
    }

    public @NotNull String display(@NotNull Party party) {
        return switch (party) {
            case Party.Personal personal -> playerName(personal.playerUuid());
            case Party.Account account -> accountName(account.accountId());
            case Party.Group group -> group.groupName();
        };
    }

    public @NotNull String playerName(@NotNull UUID playerId) {
        MinecraftServer current = server;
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

    public @NotNull String accountName(int accountId) {
        if (ModList.get().isLoaded("business")) {
            try {
                Firm firm = BusinessBridge.firmByAccountId(accountId);
                if (firm != null && firm.getDisplayName() != null) {
                    return firm.getDisplayName();
                }
            } catch (Throwable ignored) {
                // Business unavailable; fall back to Treasury
            }
        }
        TreasuryApi api = TreasuryBridge.api();
        if (api != null) {
            try {
                Account account = api.getAccountById(accountId);
                if (account != null) {
                    if (account.getDisplayName() != null && !account.getDisplayName().isBlank()) {
                        return account.getDisplayName();
                    }
                    return account.getAccountType() + " #" + accountId;
                }
            } catch (RuntimeException ignored) {
                // fall through
            }
        }
        return "Account #" + accountId;
    }

    public @Nullable UUID findPlayer(@Nullable String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        MinecraftServer current = server;
        if (current != null) {
            ServerPlayer online = current.getPlayerList().getPlayerByName(name);
            if (online != null) {
                return online.getUUID();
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

    public @NotNull Party resolveParty(@NotNull String raw, @Nullable RealtyBackend backendArg) {
        RealtyBackend target = backendArg != null ? backendArg : backend;
        String input = raw.trim();
        if (input.isEmpty()) {
            throw new PartyResolutionException("Party name is empty.");
        }
        String prefix = null;
        String body = input;
        int colon = input.indexOf(':');
        if (colon > 0 && !input.startsWith("\"")) {
            String candidate = input.substring(0, colon).toLowerCase(Locale.ROOT);
            if (isPrefix(candidate)) {
                prefix = candidate;
                body = input.substring(colon + 1);
            }
        }
        if (body.length() >= 2 && body.startsWith("\"") && body.endsWith("\"")) {
            body = body.substring(1, body.length() - 1);
        }
        if (body.isBlank()) {
            throw new PartyResolutionException("Party name is empty.");
        }
        if (body.startsWith("#")) {
            int accountId;
            try {
                accountId = Integer.parseInt(body.substring(1));
            } catch (NumberFormatException ex) {
                throw new PartyResolutionException("Account id must be a number: '" + body + "'.");
            }
            return accountById(accountId, prefix);
        }
        if (prefix == null) {
            UUID player = findPlayer(body);
            if (player != null) {
                return Party.personal(player);
            }
            TreasuryApi api = TreasuryBridge.api();
            if (api != null) {
                try {
                    Account gov = api.getGovernmentAccountByName(body);
                    if (gov != null) {
                        return Party.account(gov.getAccountId(), AccountKind.GOVERNMENT);
                    }
                } catch (RuntimeException ignored) {
                    // continue
                }
            }
            if (ModList.get().isLoaded("business")) {
                try {
                    Firm firm = BusinessBridge.firmByName(body);
                    if (firm != null && firm.getDefaultAccountId() != null) {
                        return Party.account(firm.getDefaultAccountId(), AccountKind.BUSINESS);
                    }
                } catch (Throwable ignored) {
                    // continue
                }
            }
            if (target != null) {
                Party.Group group = target.findGroupParty(body);
                if (group != null) {
                    return group;
                }
            }
            throw new PartyResolutionException("Unknown party '" + raw
                    + "'. Use a player name, gov:<name>, bus:<name>, group:<name> or #<accountId>.");
        }
        return switch (prefix) {
            case "plr", "player" -> {
                UUID player = findPlayer(body);
                if (player == null) {
                    throw new PartyResolutionException("Unknown player '" + body + "'.");
                }
                yield Party.personal(player);
            }
            case "gov", "government" -> {
                TreasuryApi api = requireTreasury();
                Account account = api.getGovernmentAccountByName(body);
                if (account == null) {
                    throw new PartyResolutionException("No government account named '" + body + "'.");
                }
                yield Party.account(account.getAccountId(), AccountKind.GOVERNMENT);
            }
            case "bus", "business" -> {
                if (!ModList.get().isLoaded("business")) {
                    throw new PartyResolutionException("The Business mod is not installed; business parties are unavailable.");
                }
                Firm firm = BusinessBridge.firmByName(body);
                if (firm == null) {
                    throw new PartyResolutionException("No firm named '" + body + "'.");
                }
                if (firm.getDefaultAccountId() == null) {
                    throw new PartyResolutionException("Firm '" + body + "' has no default Treasury account.");
                }
                yield Party.account(firm.getDefaultAccountId(), AccountKind.BUSINESS);
            }
            case "sys", "system" -> throw new PartyResolutionException(
                    "System parties can only be named by account id, e.g. sys:#12.");
            case "grp", "group" -> {
                Party.Group group = target == null ? null : target.findGroupParty(body);
                if (group == null) {
                    throw new PartyResolutionException("No mapped group party named '" + body + "'.");
                }
                yield group;
            }
            default -> throw new PartyResolutionException("Unknown party prefix '" + prefix + "'.");
        };
    }

    private static boolean isPrefix(String candidate) {
        return switch (candidate) {
            case "plr", "player", "gov", "government", "bus", "business", "sys", "system", "grp", "group" -> true;
            default -> false;
        };
    }

    private static TreasuryApi requireTreasury() {
        TreasuryApi api = TreasuryBridge.api();
        if (api == null) {
            throw new PartyResolutionException("Treasury is not available.");
        }
        return api;
    }

    private static Party.Account accountById(int accountId, @Nullable String prefix) {
        TreasuryApi api = requireTreasury();
        Account account = api.getAccountById(accountId);
        if (account == null) {
            throw new PartyResolutionException("No Treasury account with id #" + accountId + ".");
        }
        AccountKind kind = TreasuryAccountKinds.of(account.getAccountType()).orElseThrow(() ->
                new PartyResolutionException("Account #" + accountId + " is a personal account; name the player instead."));
        if (prefix != null) {
            AccountKind expected = switch (prefix) {
                case "gov", "government" -> AccountKind.GOVERNMENT;
                case "bus", "business" -> AccountKind.BUSINESS;
                case "sys", "system" -> AccountKind.SYSTEM;
                default -> null;
            };
            if (expected != null && expected != kind) {
                throw new PartyResolutionException("Account #" + accountId + " is a " + kind + " account, not " + expected + ".");
            }
        }
        Optional<AccountProblem> problem = AccountProblem.of(account, kind);
        if (problem.isPresent()) {
            String reason = switch (problem.get()) {
                case WRONG_KIND -> "is no longer a " + kind + " account";
                case ARCHIVED -> "is archived";
                case REQUIRES_AUTHORIZATION -> "requires authorization, which Realty cannot provide";
            };
            throw new PartyResolutionException("Account #" + accountId + " " + reason + ".");
        }
        return Party.account(accountId, kind);
    }
}
