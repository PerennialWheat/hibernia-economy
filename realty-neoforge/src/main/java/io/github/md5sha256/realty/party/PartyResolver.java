package io.github.md5sha256.realty.party;

import com.mojang.authlib.GameProfile;
import io.github.md5sha256.realty.api.AccountKind;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.economy.HoldingAccount;
import io.github.md5sha256.realty.localisation.MessageKeys;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.Account;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Turns a {@link PartyName} into a {@link Party}, the way {@code /realty} commands accept one.
 *
 * <p>A prefixed name ({@code gov:Interior}) or an id ({@code #12}, {@code gov:#12}) is looked up as
 * that type. A bare name is looked up as every type the argument accepts; it resolves when exactly
 * one type has it, and is refused, with the prefixed forms to choose from, when more than one does.
 * An account that Treasury would refuse to move money for is refused here too, so the refusal is
 * seen before the role is assigned rather than the first time a payment fails.</p>
 */
public final class PartyResolver {

    /** The refusals of an account that is gone, archived or no longer of the type it was found as. */
    private static final Set<String> UNUSABLE = Set.of(MessageKeys.PARTY_UNKNOWN_ACCOUNT,
            MessageKeys.PARTY_ARCHIVED_ACCOUNT, MessageKeys.PARTY_TYPE_MISMATCH);

    private final MinecraftServer server;
    private final TreasuryApi treasury;
    private final RealtyBackend backend;
    private final FirmLookup firms;
    private final HoldingAccount holding;

    public PartyResolver(@NotNull MinecraftServer server, @Nullable TreasuryApi treasury,
                         @NotNull RealtyBackend backend, @NotNull FirmLookup firms,
                         @NotNull HoldingAccount holding) {
        this.server = server;
        this.treasury = treasury;
        this.backend = backend;
        this.firms = firms;
        this.holding = holding;
    }

    /** What {@link #resolve} gives: the party, or a {@link PartyRefusal} saying why there is none. */
    public sealed interface Resolution permits Resolution.Resolved, PartyRefusal {
        record Resolved(@NotNull Party party, @NotNull PartyName name) implements Resolution {
            public static @NotNull Resolved player(@NotNull UUID player, @NotNull String foundBy) {
                return new Resolved(Party.personal(player), new PartyName.Typed(PartyType.PLAYER, foundBy));
            }

            public static @NotNull Resolved account(int accountId, @NotNull AccountKind kind) {
                return new Resolved(Party.account(accountId, kind),
                        new PartyName.TypedId(PartyType.of(kind), accountId));
            }

            public static @NotNull Resolved group(@NotNull Party.Group group) {
                return new Resolved(group, new PartyName.Typed(PartyType.GROUP, group.groupName()));
            }
        }
    }

    /**
     * Does blocking I/O (Treasury and the database); call it on the database executor.
     *
     * @param accepted the types the argument takes; a bare name is looked up as each of them
     * @param sender   who is resolving the name, whose own accounts a business or system name is
     *                 searched among; {@code null} for the console
     */
    public @NotNull Resolution resolve(@NotNull PartyName name, @NotNull Set<PartyType> accepted,
                                       @Nullable UUID sender) {
        return switch (name) {
            case PartyName.Bare bare -> resolveBare(bare.name(), accepted, sender);
            case PartyName.Typed typed -> resolveTyped(typed.type(), typed.name(), accepted, sender);
            case PartyName.Id id -> resolveId(id.accountId(), null, accepted, id.shown());
            case PartyName.TypedId id -> resolveId(id.accountId(), id.type(), accepted, id.shown());
        };
    }

    // --- By name ---

    private @NotNull Resolution resolveTyped(@NotNull PartyType type, @NotNull String name,
                                             @NotNull Set<PartyType> accepted, @Nullable UUID sender) {
        if (!accepted.contains(type)) {
            return notAccepted(accepted, name);
        }
        if (treasury == null && type != PartyType.PLAYER) {
            return new PartyRefusal(MessageKeys.PARTY_REQUIRES_TREASURY, name);
        }
        Lookups lookups = new Lookups(sender);
        Resolution found = find(type, name, lookups, true);
        return found != null ? found : notFound(type, name, lookups);
    }

    private @NotNull Resolution resolveBare(@NotNull String name, @NotNull Set<PartyType> accepted,
                                            @Nullable UUID sender) {
        Set<PartyType> usable = treasury != null ? accepted
                : accepted.contains(PartyType.PLAYER) ? PartyType.PLAYERS : Set.of();
        if (usable.isEmpty()) {
            return new PartyRefusal(MessageKeys.PARTY_REQUIRES_TREASURY, name);
        }
        Lookups lookups = new Lookups(sender);
        Map<PartyType, Resolution> matches = new EnumMap<>(PartyType.class);
        List<Resolution> unusable = new ArrayList<>();
        for (PartyType type : usable) {
            Resolution match = find(type, name, lookups, false);
            if (match == null) {
                continue;
            }
            if (canNeverBeUsed(match)) {
                unusable.add(match);
            } else {
                matches.put(type, match);
            }
        }
        if (matches.isEmpty()) {
            return unusable.size() == 1 ? unusable.getFirst() : new PartyRefusal(MessageKeys.PARTY_NOT_FOUND, name);
        }
        if (matches.size() > 1) {
            String choices = matches.keySet().stream().map(type -> type.typed(name)).collect(Collectors.joining(", "));
            return new PartyRefusal(MessageKeys.PARTY_AMBIGUOUS_NAME, name, Map.of(PartyPlaceholders.CHOICES, choices));
        }
        return matches.values().iterator().next();
    }

    private static boolean canNeverBeUsed(@NotNull Resolution match) {
        return match instanceof PartyRefusal refusal && UNUSABLE.contains(refusal.messageKey());
    }

    private @Nullable Resolution find(@NotNull PartyType type, @NotNull String name, @NotNull Lookups lookups,
                                      boolean includeArchived) {
        return switch (type) {
            case PLAYER -> {
                UUID player = findPlayer(name);
                yield player != null ? Resolution.Resolved.player(player, name) : null;
            }
            case GOVERNMENT -> treasury == null ? null
                    : found(treasury.getGovernmentAccountByName(name), AccountKind.GOVERNMENT, name, includeArchived);
            case BUSINESS -> searchesOwnAccounts(type, lookups)
                    ? findOwn(name, AccountKind.BUSINESS, lookups, includeArchived)
                    : treasury == null ? null
                    : found(firmAccount(Objects.requireNonNull(lookups.firms), name), AccountKind.BUSINESS, name,
                            includeArchived);
            case SYSTEM -> findOwn(name, AccountKind.SYSTEM, lookups, includeArchived);
            case GROUP -> {
                Party.Group group = backend.findGroupParty(name);
                yield group != null ? checkGroup(group, name) : null;
            }
        };
    }

    private static boolean searchesOwnAccounts(@NotNull PartyType type, @NotNull Lookups lookups) {
        return type == PartyType.SYSTEM || type == PartyType.BUSINESS && lookups.firms == null;
    }

    private @Nullable UUID findPlayer(@NotNull String name) {
        ServerPlayer online = server.getPlayerList().getPlayerByName(name);
        if (online != null) {
            return online.getUUID();
        }
        if (server.getProfileCache() != null) {
            Optional<GameProfile> cached = server.getProfileCache().get(name);
            if (cached.isPresent() && cached.get().getId() != null) {
                return cached.get().getId();
            }
        }
        try {
            return UUID.fromString(name);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private @Nullable Account firmAccount(@NotNull FirmLookup.Firms firms, @NotNull String name) {
        OptionalInt id = firms.defaultAccountId(name);
        return treasury == null || id.isEmpty() ? null : treasury.getAccountById(id.getAsInt());
    }

    private @Nullable Resolution found(@Nullable Account account, @NotNull AccountKind kind, @NotNull String name,
                                       boolean includeArchived) {
        if (account == null || account.isArchived() && !includeArchived) {
            return null;
        }
        return checkAccount(account, kind, name);
    }

    private @Nullable Resolution findOwn(@NotNull String name, @NotNull AccountKind kind, @NotNull Lookups lookups,
                                         boolean includeArchived) {
        if (treasury == null) {
            return null;
        }
        List<Account> matches = lookups.ownAccounts().stream()
                .filter(account -> TreasuryAccountKinds.is(account.getAccountType(), kind))
                .filter(account -> name.equalsIgnoreCase(account.getDisplayName()))
                .filter(account -> includeArchived || !account.isArchived())
                .toList();
        if (matches.isEmpty()) {
            return null;
        }
        if (matches.size() > 1) {
            return refused(MessageKeys.PARTY_ACCOUNT_AMBIGUOUS, name, PartyType.of(kind));
        }
        Account account = matches.getFirst();
        return checkAccount(account, kind, name);
    }

    private @NotNull Resolution notFound(@NotNull PartyType type, @NotNull String name, @NotNull Lookups lookups) {
        return switch (type) {
            case PLAYER -> new PartyRefusal(MessageKeys.PARTY_PLAYER_NOT_FOUND, name);
            case GROUP -> new PartyRefusal(MessageKeys.PARTY_GROUP_NOT_MAPPED, name);
            case GOVERNMENT, BUSINESS, SYSTEM -> searchesOwnAccounts(type, lookups) && lookups.sender == null
                    ? refused(MessageKeys.PARTY_CONSOLE_NEEDS_ID, name, type)
                    : refused(MessageKeys.PARTY_UNKNOWN_ACCOUNT, name, type);
        };
    }

    // --- By id ---

    private @NotNull Resolution resolveId(int accountId, @Nullable PartyType type, @NotNull Set<PartyType> accepted,
                                          @NotNull String shown) {
        if (type != null && !accepted.contains(type)) {
            return notAccepted(accepted, shown);
        }
        if (treasury == null) {
            return new PartyRefusal(MessageKeys.PARTY_REQUIRES_TREASURY, shown);
        }
        Account account = treasury.getAccountById(accountId);
        if (account == null) {
            return new PartyRefusal(MessageKeys.PARTY_UNKNOWN_ID, shown);
        }
        Optional<AccountKind> found = TreasuryAccountKinds.of(account.getAccountType());
        if (found.isEmpty()) {
            return new PartyRefusal(MessageKeys.PARTY_PERSONAL_ACCOUNT_ID, shown);
        }
        AccountKind kind = found.get();
        PartyType actual = PartyType.of(kind);
        if (type != null && type != actual) {
            return refused(MessageKeys.PARTY_TYPE_MISMATCH, shown, type);
        }
        if (!accepted.contains(actual)) {
            return notAccepted(accepted, shown);
        }
        return checkAccount(account, kind, shown);
    }

    // --- Checks common to every account found ---

    private @NotNull Resolution checkGroup(@NotNull Party.Group group, @NotNull String name) {
        if (treasury == null) {
            return refused(MessageKeys.PARTY_UNKNOWN_ACCOUNT, name, PartyType.GROUP);
        }
        Account account = treasury.getAccountById(group.accountId());
        if (account == null) {
            return refused(MessageKeys.PARTY_UNKNOWN_ACCOUNT, name, PartyType.GROUP);
        }
        return check(account, group.accountKind(), name, Resolution.Resolved.group(group));
    }

    private @NotNull Resolution checkAccount(@NotNull Account account, @NotNull AccountKind kind,
                                             @NotNull String name) {
        return check(account, kind, name, Resolution.Resolved.account(account.getAccountId(), kind));
    }

    private @NotNull Resolution check(@NotNull Account account, @NotNull AccountKind kind,
                                      @NotNull String name, @NotNull Resolution.Resolved found) {
        Optional<AccountProblem> problem = AccountProblem.of(account, kind);
        if (problem.isEmpty()) {
            return this.holding.isPaidInto(found.party())
                    ? new PartyRefusal(MessageKeys.PARTY_HOLDING_ACCOUNT, name) : found;
        }
        return switch (problem.get()) {
            case WRONG_KIND -> refused(MessageKeys.PARTY_TYPE_MISMATCH, name, PartyType.of(kind));
            case ARCHIVED -> new PartyRefusal(MessageKeys.PARTY_ARCHIVED_ACCOUNT, name);
            case REQUIRES_AUTHORIZATION -> new PartyRefusal(MessageKeys.PARTY_REQUIRES_AUTHORIZATION, name);
        };
    }

    private static @NotNull Resolution notAccepted(@NotNull Set<PartyType> accepted, @NotNull String shown) {
        return new PartyRefusal(MessageKeys.PARTY_NOT_ACCEPTED, shown,
                Map.of(PartyPlaceholders.TYPES, PartyType.prefixes(accepted)));
    }

    private static @NotNull PartyRefusal refused(@NotNull String messageKey, @NotNull String name,
                                                 @NotNull PartyType type) {
        return new PartyRefusal(messageKey, name, Map.of(PartyPlaceholders.TYPE, type.typeName()));
    }

    private final class Lookups {

        private final @Nullable UUID sender;
        private final FirmLookup.@Nullable Firms firms;
        private @Nullable List<Account> ownAccounts;

        Lookups(@Nullable UUID sender) {
            this.sender = sender;
            this.firms = PartyResolver.this.firms.current().orElse(null);
        }

        @NotNull List<Account> ownAccounts() {
            if (ownAccounts == null) {
                ownAccounts = sender == null || treasury == null ? List.of() : treasury.getAccountsByMember(sender);
            }
            return ownAccounts;
        }
    }
}
