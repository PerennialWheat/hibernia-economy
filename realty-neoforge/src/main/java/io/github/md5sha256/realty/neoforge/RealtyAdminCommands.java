package io.github.md5sha256.realty.neoforge;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.access.AccessTarget;
import io.github.md5sha256.realty.access.PlotAccessName;
import io.github.md5sha256.realty.api.ActorContext;
import io.github.md5sha256.realty.api.CurrencyFormatter;
import io.github.md5sha256.realty.api.DurationFormatter;
import io.github.md5sha256.realty.api.FeeSide;
import io.github.md5sha256.realty.api.LeaseholdModificationStatus;
import io.github.md5sha256.realty.api.LevyDefinition;
import io.github.md5sha256.realty.api.LevyRule;
import io.github.md5sha256.realty.api.LevyTier;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.command.util.LeaseholdChangeSummary;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedPolygonalRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import io.github.md5sha256.realty.command.util.SetRouting;
import io.github.md5sha256.realty.command.util.SubregionSelectionValidator;
import io.github.md5sha256.realty.database.SqlSessionWrapper;
import io.github.md5sha256.realty.database.entity.FreeholdContractEntity;
import io.github.md5sha256.realty.database.entity.GroupMapping;
import io.github.md5sha256.realty.database.entity.LeaseholdContractEntity;
import io.github.md5sha256.realty.database.entity.LeaseholdModificationView;
import io.github.md5sha256.realty.database.entity.PlotAccessEntity;
import io.github.md5sha256.realty.economy.PaymentResult;
import io.github.md5sha256.realty.event.RealtyEvents;
import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.localisation.MessageKeys;
import io.github.md5sha256.realty.party.FirmStaff;
import io.github.md5sha256.realty.party.PartyName;
import io.github.md5sha256.realty.party.PartyRefusal;
import io.github.md5sha256.realty.party.PartyResolver;
import io.github.md5sha256.realty.party.PartyType;
import io.github.md5sha256.realty.settings.Settings;
import io.paradaux.treasury.api.TreasuryApi;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Feature command groups attached to {@code /realty}: plot access (add/remove), set/unset (with
 * scheduling/requests and --now), modify, terminate, rentable, rename, redefine, sync, group,
 * fee and levy.
 */
final class RealtyAdminCommands {

    private enum HolderTest { MANAGES, REASSIGNS, DISPOSES }

    private record Routed(ActorContext actor, SetRouting.Outcome outcome, @Nullable LeaseholdContractEntity lease) {
        boolean vacantOnly() {
            return outcome instanceof SetRouting.Outcome.ApplyNow applyNow && applyNow.vacantOnly();
        }
    }

    private final Realty realty;
    private final RealtyCommandSupport sup;

    RealtyAdminCommands(@NotNull Realty realty, @NotNull RealtyCommandSupport sup) {
        this.realty = realty;
        this.sup = sup;
    }

    void attach(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(addRemoveNode("add", true));
        root.then(addRemoveNode("remove", false));
        root.then(setNode());
        root.then(unsetNode());
        root.then(modifyNode());
        root.then(terminateNode());
        root.then(Commands.literal("rentable")
                .then(Commands.argument("accepting", BoolArgumentType.bool())
                        .executes(ctx -> rentable(ctx, BoolArgumentType.getBool(ctx, "accepting"), ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> rentable(ctx, BoolArgumentType.getBool(ctx, "accepting"),
                                        RealtyCommandSupport.s(ctx, "args"))))))
        .then(Commands.literal("rename")
                .then(RealtyCommandSupport.wordArg("region").suggests(REGION_SUGGESTIONS)
                        .then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(this::rename))))
        .then(Commands.literal("redefine")
                .then(RealtyCommandSupport.wordArg("region").suggests(REGION_SUGGESTIONS)
                        .executes(this::redefine)))
        .then(Commands.literal("sync").executes(this::sync))
        .then(groupNode())
        .then(feeNode())
        .then(levyNode());
    }

    private static final com.mojang.brigadier.suggestion.SuggestionProvider<CommandSourceStack> REGION_SUGGESTIONS =
            (ctx, builder) -> {
                List<String> ids = new ArrayList<>();
                RealtyBackend backend = Realty.backend();
                if (backend != null) {
                    try {
                        for (RealtyBackend.RegionWithState region : backend.getAllRegionsWithState()) {
                            ids.add(region.region().worldGuardRegionId());
                        }
                    } catch (RuntimeException ignored) {
                        // best effort
                    }
                }
                return net.minecraft.commands.SharedSuggestionProvider.suggest(ids, builder);
            };

    // =============================================================================================
    // add / remove (plot access)
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> addRemoveNode(String literal, boolean add) {
        return Commands.literal(literal)
                .then(RealtyCommandSupport.greedyArg("args")
                        .executes(ctx -> editAccess(ctx, RealtyCommandSupport.s(ctx, "args"), add)));
    }

    private int editAccess(CommandContext<CommandSourceStack> ctx, String rawArgs, boolean add) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        String node = add ? "realty.command.add" : "realty.command.remove";
        if (!Permissions.has(source, node)) {
            sup.fail(source, add ? MessageKeys.ADD_NO_PERMISSION : MessageKeys.REMOVE_NO_PERMISSION);
            return 0;
        }
        List<String> tokens = RealtyCommandSupport.tokenize(rawArgs);
        if (tokens.isEmpty()) {
            sup.plainFail(source, "Usage: /realty " + (add ? "add" : "remove") + " <player|party|group:name> [region]");
            return 0;
        }
        String targetArg = tokens.get(0);
        String regionArg = tokens.size() > 1 ? tokens.get(1) : null;
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, true);
        if (ref == null) {
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        UUID playerId = player == null ? null : player.getUUID();
        boolean bypass = Permissions.has(source, node + ".others") || Permissions.isAdmin(source);
        boolean directOwner = playerId != null && RegionOps.worldGuardAvailable()
                && WorldGuardBridge.isOwnerOrInherited(ref.level(), ref.id(), playerId);
        WorldGuardBridge.Domain wgMembers = WorldGuardBridge.members(ref.level(), ref.id());
        Set<UUID> memberPlayers = wgMembers == null ? Set.of() : wgMembers.players();
        Set<String> memberGroups = wgMembers == null ? Set.of() : wgMembers.groups();

        PlotAccessName.Parsed parsed = PlotAccessName.parse(targetArg);
        if (parsed instanceof PlotAccessName.Parsed.Refused refused) {
            sup.sendRefusal(source, refused.refusal());
            return 0;
        }
        PlotAccessName name = ((PlotAccessName.Parsed.Ok) parsed).name();

        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = playerId == null ? ActorContext.console()
                        : realty.actors().forRegion(playerId, bypass, ref);
                boolean mayAct = playerId == null || bypass || mayManage(backend, actor, ref, directOwner);
                if (!mayAct) {
                    realty.mainThread().execute(() -> sup.fail(source,
                            add ? MessageKeys.ADD_NO_PERMISSION : MessageKeys.REMOVE_NO_PERMISSION));
                    return;
                }
                PartyResolver resolver = realty.partyResolver();
                if (resolver == null) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.COMMON_ERROR,
                            Placeholder.unparsed("error", "Party resolution is not ready yet.")));
                    return;
                }
                if (add) {
                    handleAdd(source, backend, ref, name, resolver, playerId, actor, memberPlayers, memberGroups);
                } else {
                    handleRemove(source, backend, ref, name, resolver, playerId, memberPlayers, memberGroups);
                }
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source,
                        add ? MessageKeys.ADD_CHECK_PERMISSIONS_ERROR : MessageKeys.REMOVE_CHECK_PERMISSIONS_ERROR, failure));
            }
        });
        return 1;
    }

    private boolean mayManage(RealtyBackend backend, ActorContext actor, RegionOps.RegionRef ref, boolean directOwner) {
        FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
        LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
        if (freehold != null) {
            Party titleHolder = freehold.titleHolderParty();
            return titleHolder != null ? actor.mayManage(titleHolder) : directOwner || actor.mayDispose(freehold);
        }
        if (lease != null) {
            return (lease.tenantId() != null && directOwner) || actor.mayManage(lease.landlord());
        }
        return directOwner;
    }

    private void handleAdd(CommandSourceStack source, RealtyBackend backend, RegionOps.RegionRef ref,
                           PlotAccessName name, PartyResolver resolver, @Nullable UUID playerId, ActorContext actor,
                           Set<UUID> memberPlayers, Set<String> memberGroups) {
        String regionId = ref.id();
        UUID worldId = ref.worldId();
        // WorldGuard takes any permission group, so a group named with its prefix needs no account.
        if (name.name() instanceof PartyName.Typed typed && typed.type() == PartyType.GROUP) {
            String group = typed.name();
            realty.mainThread().execute(() -> {
                try {
                    if (memberGroups.contains(group.toLowerCase(Locale.ROOT))) {
                        sup.fail(source, MessageKeys.ADD_ALREADY_ADDED,
                                Placeholder.unparsed("target", group), Placeholder.unparsed("region", regionId));
                        return;
                    }
                    WorldGuardBridge.addGroup(ref.level(), regionId, group);
                    sup.info(source, MessageKeys.ADD_SUCCESS_GROUP,
                            Placeholder.unparsed("group", group), Placeholder.unparsed("region", regionId));
                } catch (Throwable failure) {
                    sup.failError(source, MessageKeys.COMMON_ERROR, failure);
                }
            });
            return;
        }
        var resolution = resolver.resolve(name.name(), Set.of(PartyType.PLAYER, PartyType.GOVERNMENT,
                PartyType.BUSINESS, PartyType.GROUP), playerId);
        if (resolution instanceof PartyRefusal refusal) {
            realty.mainThread().execute(() -> sup.sendRefusal(source, refusal));
            return;
        }
        if (!(resolution instanceof PartyResolver.Resolution.Resolved resolved)) {
            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.COMMON_ERROR,
                    Placeholder.unparsed("error", "Could not resolve that party.")));
            return;
        }
        Party party = resolved.party();
        if (name.name() instanceof PartyName.Bare && !(party instanceof Party.Personal)) {
            PartyType type = switch (party) {
                case Party.Account account -> PartyType.of(account.kind());
                case Party.Group ignored -> PartyType.GROUP;
                default -> PartyType.PLAYER;
            };
            String example = type.typed(name.name().shown()) + (name.role().isEmpty() ? "" : "/" + name.role());
            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.ACCESS_NAME_NEEDS_PREFIX,
                    Placeholder.unparsed("name", name.name().shown()),
                    Placeholder.unparsed("example", example)));
            return;
        }
        if (party instanceof Party.Personal personal) {
            UUID target = personal.playerUuid();
            if (!name.role().isEmpty()) {
                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.ACCESS_ROLE_NEEDS_PREFIX,
                        Placeholder.unparsed("example", "bus:Firm/" + name.role())));
                return;
            }
            boolean recorded = backend.plotAccess(regionId, worldId).recorded().contains(target);
            boolean alreadyMember = memberPlayers.contains(target) && !recorded;
            if (recorded) {
                backend.recordAccessMembers(regionId, worldId, Set.of(), Set.of(target));
            }
            realty.mainThread().execute(() -> {
                try {
                    WorldGuardBridge.addMember(ref.level(), regionId, target);
                } catch (Throwable failure) {
                    sup.failError(source, MessageKeys.COMMON_ERROR, failure);
                    return;
                }
                String shown = realty.partyNames().playerName(target);
                if (alreadyMember) {
                    sup.fail(source, MessageKeys.ADD_ALREADY_ADDED,
                            Placeholder.unparsed("target", shown), Placeholder.unparsed("region", regionId));
                } else {
                    sup.info(source, MessageKeys.ADD_SUCCESS,
                            Placeholder.unparsed("target", shown), Placeholder.unparsed("region", regionId));
                }
            });
            return;
        }
        if (party instanceof Party.Group group) {
            realty.mainThread().execute(() -> {
                try {
                    boolean exists = memberGroups.contains(group.groupName().toLowerCase(Locale.ROOT));
                    if (exists) {
                        sup.fail(source, MessageKeys.ADD_ALREADY_ADDED,
                                Placeholder.unparsed("target", group.groupName()),
                                Placeholder.unparsed("region", regionId));
                        return;
                    }
                    WorldGuardBridge.addGroup(ref.level(), regionId, group.groupName());
                    sup.info(source, MessageKeys.ADD_SUCCESS_GROUP,
                            Placeholder.unparsed("group", group.groupName()),
                            Placeholder.unparsed("region", regionId));
                } catch (Throwable failure) {
                    sup.failError(source, MessageKeys.COMMON_ERROR, failure);
                }
            });
            return;
        }
        Party.Account account = (Party.Account) party;
        String role = name.role();
        String firmName = null;
        if (account.kind() == io.github.md5sha256.realty.api.AccountKind.BUSINESS) {
            FirmStaff.Result staff = realty.firmStaff().forAccount(account.accountId());
            if (staff instanceof FirmStaff.Result.Unavailable) {
                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.ACCESS_BUSINESS_REQUIRED));
                return;
            }
            if (!(staff instanceof FirmStaff.Result.Staff firm)) {
                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PARTY_UNKNOWN_ACCOUNT,
                        Placeholder.unparsed("name", name.name().shown()),
                        Placeholder.unparsed("type", PartyType.BUSINESS.typeName())));
                return;
            }
            if (firm.disbanded()) {
                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PARTY_ARCHIVED_ACCOUNT,
                        Placeholder.unparsed("name", firm.name())));
                return;
            }
            firmName = firm.name();
            if (!role.isEmpty()) {
                var roles = realty.firmStaff().roles(firm.firmId());
                if (roles.isEmpty()) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.ACCESS_BUSINESS_REQUIRED));
                    return;
                }
                String wanted = role;
                var match = roles.get().stream().filter(r -> r.equalsIgnoreCase(wanted)).findFirst();
                if (match.isEmpty()) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.ACCESS_UNKNOWN_ROLE,
                            Placeholder.unparsed("firm", firm.name()),
                            Placeholder.unparsed("role", wanted)));
                    return;
                }
                role = match.get();
            }
        } else if (!name.role().isEmpty()) {
            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.ACCESS_ROLE_NEEDS_PREFIX,
                    Placeholder.unparsed("example", "bus:Firm/" + name.role())));
            return;
        }
        final String canonicalRole = role;
        final String finalFirmName = firmName;
        RealtyBackend.AddAccessResult result = backend.addPlotAccess(regionId, worldId, account, canonicalRole, playerId);
        realty.mainThread().execute(() -> {
            switch (result) {
                case ADDED -> {
                    realty.plotAccess().syncRegion(regionId, worldId);
                    String accountName = finalFirmName != null ? finalFirmName
                            : realty.partyNames().accountName(account.accountId());
                    if (!canonicalRole.isEmpty()) {
                        sup.info(source, MessageKeys.ADD_SUCCESS_ROLE,
                                Placeholder.unparsed("firm", accountName),
                                Placeholder.unparsed("role", canonicalRole),
                                Placeholder.unparsed("region", regionId));
                    } else if (finalFirmName != null) {
                        sup.info(source, MessageKeys.ADD_SUCCESS_STAFF,
                                Placeholder.unparsed("firm", accountName),
                                Placeholder.unparsed("region", regionId));
                    } else {
                        sup.info(source, MessageKeys.ADD_SUCCESS_GOVERNMENT,
                                Placeholder.unparsed("account", accountName),
                                Placeholder.unparsed("region", regionId));
                    }
                }
                case ALREADY_ADDED -> sup.fail(source, MessageKeys.ADD_ALREADY_ADDED,
                        Placeholder.unparsed("target", finalFirmName != null ? finalFirmName
                                : realty.partyNames().accountName(account.accountId())),
                        Placeholder.unparsed("region", regionId));
                case NOT_REGISTERED -> sup.fail(source, MessageKeys.ADD_NOT_REGISTERED,
                        Placeholder.unparsed("region", regionId));
            }
        });
    }

    private void handleRemove(CommandSourceStack source, RealtyBackend backend, RegionOps.RegionRef ref,
                              PlotAccessName name, PartyResolver resolver, @Nullable UUID playerId,
                              Set<UUID> memberPlayers, Set<String> memberGroups) {
        String regionId = ref.id();
        UUID worldId = ref.worldId();
        // 1. An existing access entry that fits this name/role.
        RealtyBackend.PlotAccessState state = backend.plotAccess(regionId, worldId);
        for (PlotAccessEntity entry : state.entries()) {
            Party.Account account = new Party.Account(entry.accountId(), entry.accountKind());
            String shown;
            if (entry.accountKind() == io.github.md5sha256.realty.api.AccountKind.BUSINESS) {
                var staff = realty.firmStaff().forAccount(entry.accountId());
                shown = staff instanceof FirmStaff.Result.Staff firm ? firm.name()
                        : realty.partyNames().accountName(entry.accountId());
            } else {
                shown = realty.partyNames().accountName(entry.accountId());
            }
            if (PartyName.same(entry.roleName(), name.role()) && name.name().fits(account, shown)) {
                boolean removed = backend.removePlotAccess(regionId, worldId, account, entry.roleName());
                realty.mainThread().execute(() -> {
                    if (!removed) {
                        sup.fail(source, MessageKeys.REMOVE_NOT_FOUND,
                                Placeholder.unparsed("target", name.name().shown()),
                                Placeholder.unparsed("region", regionId));
                        return;
                    }
                    realty.plotAccess().syncRegion(regionId, worldId);
                    if (!entry.roleName().isEmpty()) {
                        sup.info(source, MessageKeys.REMOVE_SUCCESS_ROLE,
                                Placeholder.unparsed("firm", shown),
                                Placeholder.unparsed("role", entry.roleName()),
                                Placeholder.unparsed("region", regionId));
                    } else if (entry.accountKind() == io.github.md5sha256.realty.api.AccountKind.BUSINESS) {
                        sup.info(source, MessageKeys.REMOVE_SUCCESS_STAFF,
                                Placeholder.unparsed("firm", shown), Placeholder.unparsed("region", regionId));
                    } else {
                        sup.info(source, MessageKeys.REMOVE_SUCCESS_GOVERNMENT,
                                Placeholder.unparsed("account", shown), Placeholder.unparsed("region", regionId));
                    }
                });
                return;
            }
        }
        // 2. A permission group named with grp:.
        if (name.name() instanceof PartyName.Typed typed && typed.type() == PartyType.GROUP) {
            String group = typed.name().toLowerCase(Locale.ROOT);
            realty.mainThread().execute(() -> {
                try {
                    if (!memberGroups.contains(group)) {
                        sup.fail(source, MessageKeys.REMOVE_NOT_FOUND,
                                Placeholder.unparsed("target", typed.name()), Placeholder.unparsed("region", regionId));
                        return;
                    }
                    WorldGuardBridge.removeGroup(ref.level(), regionId, typed.name());
                    sup.info(source, MessageKeys.REMOVE_SUCCESS_GROUP,
                            Placeholder.unparsed("group", typed.name()), Placeholder.unparsed("region", regionId));
                } catch (Throwable failure) {
                    sup.failError(source, MessageKeys.COMMON_ERROR, failure);
                }
            });
            return;
        }
        // 3. A player member (matched by known name or UUID).
        UUID target = null;
        for (UUID member : memberPlayers) {
            if (PartyName.same(realty.partyNames().playerName(member), name.name().shown())
                    || member.toString().equalsIgnoreCase(name.name().shown())) {
                target = member;
                break;
            }
        }
        if (target == null) {
            target = realty.partyNames().findPlayer(name.name().shown());
        }
        UUID finalTarget = target;
        if (finalTarget == null) {
            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.REMOVE_NOT_FOUND,
                    Placeholder.unparsed("target", name.name().shown()), Placeholder.unparsed("region", regionId)));
            return;
        }
        boolean recorded = state.recorded().contains(finalTarget);
        boolean member = memberPlayers.contains(finalTarget);
        realty.mainThread().execute(() -> {
            try {
                if (!member) {
                    sup.fail(source, MessageKeys.REMOVE_NOT_FOUND,
                            Placeholder.unparsed("target", realty.partyNames().playerName(finalTarget)),
                            Placeholder.unparsed("region", regionId));
                    return;
                }
                WorldGuardBridge.removeMember(ref.level(), regionId, finalTarget);
                if (recorded) {
                    realty.executors().dbExec().execute(() ->
                            backend.recordAccessMembers(regionId, worldId, Set.of(), Set.of(finalTarget)));
                }
                realty.plotAccess().syncRegion(regionId, worldId);
                sup.info(source, MessageKeys.REMOVE_SUCCESS,
                        Placeholder.unparsed("target", realty.partyNames().playerName(finalTarget)),
                        Placeholder.unparsed("region", regionId));
            } catch (Throwable failure) {
                sup.failError(source, MessageKeys.COMMON_ERROR, failure);
            }
        });
    }

    // =============================================================================================
    // set / unset
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> setNode() {
        return Commands.literal("set")
                .then(Commands.literal("price")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> setPrice(ctx, RealtyCommandSupport.d(ctx, "amount"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> setPrice(ctx, RealtyCommandSupport.d(ctx, "amount"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("rent")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> setPrice(ctx, RealtyCommandSupport.d(ctx, "amount"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> setPrice(ctx, RealtyCommandSupport.d(ctx, "amount"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("duration")
                        .then(Commands.argument("duration", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> setDuration(ctx, RealtyCommandSupport.s(ctx, "duration"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> setDuration(ctx, RealtyCommandSupport.s(ctx, "duration"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("maxextensions")
                        .then(Commands.argument("count", IntegerArgumentType.integer(-1))
                                .executes(ctx -> setMaxExtensions(ctx, RealtyCommandSupport.i(ctx, "count"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> setMaxExtensions(ctx, RealtyCommandSupport.i(ctx, "count"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("max-renewals")
                        .then(Commands.argument("count", IntegerArgumentType.integer(-1))
                                .executes(ctx -> setMaxExtensions(ctx, RealtyCommandSupport.i(ctx, "count"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> setMaxExtensions(ctx, RealtyCommandSupport.i(ctx, "count"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("landlord")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> setLandlord(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("titleholder")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> setTitleHolder(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("tenant")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> setTenant(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("authority")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> setAuthority(ctx, RealtyCommandSupport.s(ctx, "args")))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> unsetNode() {
        return Commands.literal("unset")
                .then(Commands.literal("price")
                        .executes(ctx -> unsetPrice(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> unsetPrice(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("rent")
                        .executes(ctx -> unsetPrice(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> unsetPrice(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("titleholder")
                        .executes(ctx -> unsetTitleHolder(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> unsetTitleHolder(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("tenant")
                        .executes(ctx -> unsetTenant(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> unsetTenant(ctx, RealtyCommandSupport.s(ctx, "args")))));
    }

    /** Routes a set/unset change: runs DB/actor reads off-thread and calls {@code onRouted} on the server thread. */
    private void route(CommandSourceStack source, RegionOps.RegionRef ref, SetRouting.Kind kind, HolderTest holderTest,
                       String othersNode, boolean now, boolean unlimited, Party[] extra,
                       BiConsumer<Routed, String> onRefused, java.util.function.Consumer<Routed> onRouted) {
        ServerPlayer player = source.getPlayer();
        UUID playerId = player == null ? null : player.getUUID();
        boolean bypass = player != null && Permissions.has(source, othersNode);
        boolean mayUseNow = player == null || Permissions.has(source, "realty.command.set.now");
        realty.executors().dbExec().execute(() -> {
            try {
                RealtyBackend backend = realty.backend();
                ActorContext actor = playerId == null ? ActorContext.console()
                        : realty.actors().forRegion(playerId, bypass, ref, extra);
                FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
                LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
                Party holder = SetRouting.holderOf(freehold, lease);
                boolean holds = holder != null && switch (holderTest) {
                    case MANAGES -> actor.mayManage(holder);
                    case REASSIGNS -> actor.mayReassign(holder);
                    case DISPOSES -> lease == null ? actor.mayDispose(freehold) : actor.mayManage(holder);
                };
                boolean tenant = SetRouting.isTenant(actor, lease);
                boolean canPropose = lease != null && SetRouting.canPropose(actor, lease);
                SetRouting.Outcome outcome = SetRouting.decide(SetRouting.tenureOf(freehold, lease), kind, tenant,
                        holds, mayUseNow, now, unlimited, canPropose);
                Routed routed = new Routed(actor, outcome, lease);
                realty.mainThread().execute(() -> {
                    if (outcome instanceof SetRouting.Outcome.Refused refused) {
                        String key = switch (refused.reason()) {
                            case NOT_HOLDER -> lease != null ? MessageKeys.SET_NOT_LANDLORD : null;
                            case NEEDS_NOW -> MessageKeys.SET_RENTED_NEEDS_NOW;
                            case NOW_NOT_PERMITTED -> MessageKeys.SET_RENTED_NO_NOW_PERMISSION;
                            case LEASE_ENDING -> MessageKeys.MODIFY_TERMINATING;
                            case UNLIMITED_NEEDS_NOW -> MessageKeys.SET_UNLIMITED_NEEDS_NOW;
                            case CONSOLE_NEEDS_NOW -> MessageKeys.SET_CONSOLE_NEEDS_NOW;
                        };
                        if (key != null) {
                            sup.fail(source, key, Placeholder.unparsed("region", ref.id()));
                        } else {
                            onRefused.accept(routed, ref.id());
                        }
                    } else {
                        onRouted.accept(routed);
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.SET_CHECK_PERMISSIONS_ERROR, failure));
            }
        });
    }

    private int setPrice(CommandContext<CommandSourceStack> ctx, double price, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.set.price", "set region prices")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        route(source, ref, SetRouting.Kind.TERM, HolderTest.DISPOSES, "realty.command.set.price.others",
                opts.now, false, new Party[0],
                (routed, regionId) -> sup.fail(source, MessageKeys.SET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    if (routed.outcome() instanceof SetRouting.Outcome.ApplyNow) {
                        RealtyBackend.SetPriceResult result = backend.setPrice(ref.id(), ref.worldId(), price,
                                routed.actor(), routed.vacantOnly());
                        handleSetPrice(source, ref, price, result);
                    } else {
                        propose(source, ref, routed, price, null, null);
                    }
                });
        return 1;
    }

    private void handleSetPrice(CommandSourceStack source, RegionOps.RegionRef ref, double price,
                                RealtyBackend.SetPriceResult result) {
        switch (result) {
            case RealtyBackend.SetPriceResult.Success ignored -> {
                realty.profiles().redrawRegion(ref.id(), ref.worldId());
                sup.info(source, MessageKeys.SET_PRICE_SUCCESS,
                        Placeholder.unparsed("price", CurrencyFormatter.format(price)),
                        Placeholder.unparsed("region", ref.id()));
            }
            case RealtyBackend.SetPriceResult.NoContract ignored ->
                    sup.fail(source, MessageKeys.SET_PRICE_NO_CONTRACT, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.SetPriceResult.AuctionExists ignored ->
                    sup.fail(source, MessageKeys.SET_PRICE_AUCTION_EXISTS, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.SetPriceResult.OfferPaymentInProgress ignored ->
                    sup.fail(source, MessageKeys.SET_PRICE_OFFER_PAYMENT_IN_PROGRESS, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.SetPriceResult.BidPaymentInProgress ignored ->
                    sup.fail(source, MessageKeys.SET_PRICE_BID_PAYMENT_IN_PROGRESS, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.SetPriceResult.NotAuthorized ignored ->
                    sup.fail(source, MessageKeys.SET_NO_PERMISSION, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.SetPriceResult.Occupied ignored ->
                    sup.fail(source, MessageKeys.SET_JUST_RENTED, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.SetPriceResult.UpdateFailed ignored ->
                    sup.fail(source, MessageKeys.SET_PRICE_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
        }
    }

    private int setDuration(CommandContext<CommandSourceStack> ctx, String durationArg, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.set.duration", "set lease durations")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        long seconds;
        try {
            seconds = RealtyCommandSupport.parseDurationSeconds(durationArg);
        } catch (IllegalArgumentException failure) {
            sup.fail(source, MessageKeys.SET_DURATION_ERROR, Placeholder.unparsed("error", failure.getMessage()));
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        route(source, ref, SetRouting.Kind.TERM, HolderTest.DISPOSES, "realty.command.set.duration.others",
                opts.now, false, new Party[0],
                (routed, regionId) -> sup.fail(source, MessageKeys.SET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    if (routed.outcome() instanceof SetRouting.Outcome.ApplyNow) {
                        RealtyBackend.SetDurationResult result = backend.setDuration(ref.id(), ref.worldId(), seconds,
                                routed.actor(), routed.vacantOnly());
                        switch (result) {
                            case RealtyBackend.SetDurationResult.Success ignored -> {
                                realty.profiles().redrawRegion(ref.id(), ref.worldId());
                                sup.info(source, MessageKeys.SET_DURATION_SUCCESS,
                                        Placeholder.unparsed("duration", DurationFormatter.format(Duration.ofSeconds(seconds))),
                                        Placeholder.unparsed("region", ref.id()));
                            }
                            case RealtyBackend.SetDurationResult.NoLeaseholdContract ignored ->
                                    sup.fail(source, MessageKeys.SET_DURATION_NO_LEASEHOLD_CONTRACT,
                                            Placeholder.unparsed("region", ref.id()));
                            case RealtyBackend.SetDurationResult.NotAuthorized ignored ->
                                    sup.fail(source, MessageKeys.SET_NOT_LANDLORD, Placeholder.unparsed("region", ref.id()));
                            case RealtyBackend.SetDurationResult.Occupied ignored ->
                                    sup.fail(source, MessageKeys.SET_JUST_RENTED, Placeholder.unparsed("region", ref.id()));
                            case RealtyBackend.SetDurationResult.UpdateFailed ignored ->
                                    sup.fail(source, MessageKeys.SET_DURATION_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                        }
                    } else {
                        propose(source, ref, routed, null, seconds, null);
                    }
                });
        return 1;
    }

    private int setMaxExtensions(CommandContext<CommandSourceStack> ctx, int maxExtensions, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.set.maxextensions", "set lease extension limits")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        if (maxExtensions < -1) {
            sup.fail(source, MessageKeys.SET_MAX_EXTENSIONS_ERROR,
                    Placeholder.unparsed("error", "Max extensions must be -1 (unlimited) or greater."));
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        route(source, ref, SetRouting.Kind.TERM, HolderTest.DISPOSES, "realty.command.set.maxextensions.others",
                opts.now, maxExtensions < 0, new Party[0],
                (routed, regionId) -> sup.fail(source, MessageKeys.SET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    if (routed.outcome() instanceof SetRouting.Outcome.ApplyNow) {
                        if (!routed.actor().bypass()) {
                            Integer current = routed.lease() == null ? null : routed.lease().maxExtensions();
                            var refusal = ExtensionCap.of(source).refusalOfChange(messages(), maxExtensions, current);
                            if (refusal.isPresent()) {
                                sup.info(source, refusal.get());
                                return;
                            }
                        }
                        RealtyBackend.SetMaxRenewalsResult result = backend.setMaxRenewals(ref.id(), ref.worldId(),
                                maxExtensions, routed.actor(), routed.vacantOnly());
                        switch (result) {
                            case RealtyBackend.SetMaxRenewalsResult.Success ignored -> {
                                realty.profiles().redrawRegion(ref.id(), ref.worldId());
                                sup.info(source, MessageKeys.SET_MAX_EXTENSIONS_SUCCESS,
                                        Placeholder.unparsed("region", ref.id()),
                                        Placeholder.unparsed("maxextensions", maxExtensions < 0 ? "unlimited"
                                                : String.valueOf(maxExtensions)));
                            }
                            case RealtyBackend.SetMaxRenewalsResult.NoLeaseholdContract ignored ->
                                    sup.fail(source, MessageKeys.SET_MAX_EXTENSIONS_NO_LEASEHOLD_CONTRACT,
                                            Placeholder.unparsed("region", ref.id()));
                            case RealtyBackend.SetMaxRenewalsResult.BelowCurrentExtensions below ->
                                    sup.fail(source, MessageKeys.SET_MAX_EXTENSIONS_BELOW_CURRENT,
                                            Placeholder.unparsed("region", ref.id()),
                                            Placeholder.unparsed("current", String.valueOf(below.currentExtensions())));
                            case RealtyBackend.SetMaxRenewalsResult.NotAuthorized ignored ->
                                    sup.fail(source, MessageKeys.SET_NOT_LANDLORD, Placeholder.unparsed("region", ref.id()));
                            case RealtyBackend.SetMaxRenewalsResult.Occupied ignored ->
                                    sup.fail(source, MessageKeys.SET_JUST_RENTED, Placeholder.unparsed("region", ref.id()));
                            case RealtyBackend.SetMaxRenewalsResult.UpdateFailed ignored ->
                                    sup.fail(source, MessageKeys.SET_MAX_EXTENSIONS_UPDATE_FAILED,
                                            Placeholder.unparsed("region", ref.id()));
                        }
                    } else {
                        propose(source, ref, routed, null, null, maxExtensions);
                    }
                });
        return 1;
    }

    private void propose(CommandSourceStack source, RegionOps.RegionRef ref, Routed routed,
                         @Nullable Double price, @Nullable Long durationSeconds, @Nullable Integer maxExtensions) {
        RealtyBackend backend = realty.backend();
        RealtyBackend.ProposeModificationResult result = backend.proposeModification(ref.id(), ref.worldId(),
                routed.actor(), price, durationSeconds, maxExtensions);
        switch (result) {
            case RealtyBackend.ProposeModificationResult.Success success -> {
                sup.info(source, success.active() ? MessageKeys.MODIFY_PROPOSE_SUCCESS_LANDLORD
                                : MessageKeys.MODIFY_PROPOSE_SUCCESS_TENANT,
                        Placeholder.unparsed("region", ref.id()));
                UUID proposerId = source.getPlayer() == null ? null : source.getPlayer().getUUID();
                if (proposerId == null && routed.lease() != null && routed.lease().landlord() instanceof Party.Personal p) {
                    proposerId = p.playerUuid();
                }
                realty.events().fire(new RealtyEvents.LeaseModificationProposed(ref, success.proposerRole(),
                        proposerId, success.landlord(), success.tenantId(), success.active()));
            }
            case RealtyBackend.ProposeModificationResult.NoLeaseholdContract ignored ->
                    sup.fail(source, MessageKeys.MODIFY_NO_LEASEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.ProposeModificationResult.NotOccupied ignored ->
                    sup.fail(source, MessageKeys.SET_JUST_VACATED, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.ProposeModificationResult.Terminating ignored ->
                    sup.fail(source, MessageKeys.MODIFY_TERMINATING, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.ProposeModificationResult.NotAuthorized ignored ->
                    sup.fail(source, MessageKeys.MODIFY_NOT_AUTHORIZED, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.ProposeModificationResult.UpdateFailed ignored ->
                    sup.fail(source, MessageKeys.MODIFY_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
        }
    }

    private int setLandlord(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.set.landlord", "set lease landlords")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        if (opts.positional.isEmpty()) {
            sup.plainFail(source, "Usage: /realty set landlord <party> [region] [--now]");
            return 0;
        }
        String partyArg = opts.positional.get(0);
        String regionArg = opts.positional.size() > 1 ? opts.positional.get(1) : null;
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        Party newLandlord = sup.resolveParty(source, partyArg, PartyType.ALL);
        if (newLandlord == null) {
            return 0;
        }
        route(source, ref, SetRouting.Kind.HOLDER, HolderTest.REASSIGNS, "realty.command.set.landlord.others",
                opts.now, false, new Party[]{newLandlord},
                (routed, regionId) -> sup.fail(source, MessageKeys.SET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    if (!(routed.outcome() instanceof SetRouting.Outcome.ApplyNow)) {
                        sup.fail(source, MessageKeys.SET_RENTED_NEEDS_NOW, Placeholder.unparsed("region", ref.id()));
                        return;
                    }
                    RealtyBackend.SetLandlordResult result = backend.setLandlord(ref.id(), ref.worldId(), newLandlord,
                            routed.actor(), routed.vacantOnly());
                    switch (result) {
                        case RealtyBackend.SetLandlordResult.Success success -> {
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            sup.info(source, MessageKeys.SET_LANDLORD_SUCCESS,
                                    Placeholder.unparsed("landlord", realty.partyNames().display(newLandlord)),
                                    Placeholder.unparsed("region", ref.id()));
                        }
                        case RealtyBackend.SetLandlordResult.NoLeaseholdContract ignored ->
                                sup.fail(source, MessageKeys.SET_LANDLORD_NO_LEASEHOLD_CONTRACT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetLandlordResult.Occupied ignored ->
                                sup.fail(source, MessageKeys.SET_JUST_RENTED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetLandlordResult.NoChange ignored ->
                                sup.fail(source, MessageKeys.SET_LANDLORD_ALREADY_LANDLORD,
                                        Placeholder.unparsed("landlord", realty.partyNames().display(newLandlord)),
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetLandlordResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.SET_LANDLORD_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetLandlordResult.NotAllowedToReassign current ->
                                sup.fail(source, MessageKeys.PARTY_NOT_ALLOWED_TO_REASSIGN,
                                        Placeholder.unparsed("name", realty.partyNames().display(current.current())));
                        case RealtyBackend.SetLandlordResult.NotAllowedToAssign ignored ->
                                sup.fail(source, MessageKeys.PARTY_NOT_ALLOWED_TO_ASSIGN,
                                        Placeholder.unparsed("name", realty.partyNames().display(newLandlord)));
                    }
                });
        return 1;
    }

    private int setTitleHolder(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.set.titleholder", "set titleholders")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        if (opts.positional.isEmpty()) {
            sup.plainFail(source, "Usage: /realty set titleholder <party|none> [region] [--now]");
            return 0;
        }
        String partyArg = opts.positional.get(0);
        String regionArg = opts.positional.size() > 1 ? opts.positional.get(1) : null;
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        Party titleHolder;
        if (partyArg.equalsIgnoreCase("none") || partyArg.equalsIgnoreCase("clear")) {
            titleHolder = null;
        } else {
            titleHolder = sup.resolveParty(source, partyArg, PartyType.ALL);
            if (titleHolder == null) {
                return 0;
            }
        }
        Party[] extra = titleHolder == null ? new Party[0] : new Party[]{titleHolder};
        Party finalHolder = titleHolder;
        route(source, ref, SetRouting.Kind.HOLDER, HolderTest.DISPOSES, "realty.command.set.titleholder.others",
                opts.now, false, extra,
                (routed, regionId) -> sup.fail(source, MessageKeys.SET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    if (finalHolder != null && !routed.actor().bypass() && !SetRouting.mayGive(routed.actor(), finalHolder)) {
                        sup.fail(source, MessageKeys.SET_TITLEHOLDER_NOT_ALLOWED_TO_GIVE,
                                Placeholder.unparsed("name", realty.partyNames().display(finalHolder)));
                        return;
                    }
                    if (!(routed.outcome() instanceof SetRouting.Outcome.ApplyNow)) {
                        sup.fail(source, MessageKeys.SET_RENTED_NEEDS_NOW, Placeholder.unparsed("region", ref.id()));
                        return;
                    }
                    RealtyBackend.SetTitleHolderResult result = backend.setTitleHolder(ref.id(), ref.worldId(),
                            finalHolder, routed.actor());
                    switch (result) {
                        case RealtyBackend.SetTitleHolderResult.Success success -> {
                            if (ref.bounds() != null) {
                                applyTitleOwners(ref.level(), ref.id(), finalHolder);
                                if (finalHolder != null) {
                                    updateChildLandlords(ref.level(), ref.id(), backend, finalHolder);
                                }
                            }
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            sup.info(source, MessageKeys.SET_TITLEHOLDER_SUCCESS,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("titleholder", finalHolder == null ? "none"
                                            : realty.partyNames().display(finalHolder)));
                        }
                        case RealtyBackend.SetTitleHolderResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.SET_TITLEHOLDER_NO_FREEHOLD_CONTRACT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.SET_NO_PERMISSION, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.NoChange ignored ->
                                sup.fail(source, MessageKeys.SET_TITLEHOLDER_ALREADY_TITLEHOLDER,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.SaleInPayment ignored ->
                                sup.fail(source, MessageKeys.SET_TITLEHOLDER_SALE_IN_PAYMENT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.SET_TITLEHOLDER_UPDATE_FAILED,
                                        Placeholder.unparsed("region", ref.id()));
                    }
                });
        return 1;
    }

    private int setTenant(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.set.tenant", "set tenants")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        if (opts.positional.isEmpty()) {
            sup.plainFail(source, "Usage: /realty set tenant <player|none> [region] [--now]");
            return 0;
        }
        String playerArg = opts.positional.get(0);
        String regionArg = opts.positional.size() > 1 ? opts.positional.get(1) : null;
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID tenantId = null;
        if (!playerArg.equalsIgnoreCase("none") && !playerArg.equalsIgnoreCase("clear")) {
            Party party = sup.resolveParty(source, playerArg, PartyType.PLAYERS);
            if (party == null) {
                return 0;
            }
            tenantId = Party.playerUuidOf(party).orElse(null);
        }
        UUID finalTenantId = tenantId;
        route(source, ref, SetRouting.Kind.HOLDER, HolderTest.MANAGES, "realty.command.set.tenant.others",
                opts.now, false, new Party[0],
                (routed, regionId) -> sup.fail(source, MessageKeys.SET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    if (!(routed.outcome() instanceof SetRouting.Outcome.ApplyNow)) {
                        sup.fail(source, MessageKeys.SET_RENTED_NEEDS_NOW, Placeholder.unparsed("region", ref.id()));
                        return;
                    }
                    RealtyBackend.SetTenantResult result = backend.setTenant(ref.id(), ref.worldId(), finalTenantId,
                            routed.actor(), routed.vacantOnly());
                    switch (result) {
                        case RealtyBackend.SetTenantResult.Success success -> {
                            if (ref.bounds() != null) {
                                RegionOps.syncOwner(ref.level(), ref.id(), finalTenantId);
                            }
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            sup.info(source, MessageKeys.SET_TENANT_SUCCESS,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("tenant", finalTenantId == null ? "none"
                                            : realty.partyNames().playerName(finalTenantId)));
                        }
                        case RealtyBackend.SetTenantResult.NoLeaseholdContract ignored ->
                                sup.fail(source, MessageKeys.SET_TENANT_NO_LEASEHOLD_CONTRACT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTenantResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.SET_NOT_LANDLORD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTenantResult.Occupied ignored ->
                                sup.fail(source, MessageKeys.SET_JUST_RENTED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTenantResult.NoChange ignored ->
                                sup.fail(source, MessageKeys.SET_TENANT_ALREADY_TENANT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTenantResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.SET_TENANT_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                    }
                });
        return 1;
    }

    private int setAuthority(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.set.authority", "change a region's authority")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        if (opts.positional.isEmpty()) {
            sup.plainFail(source, "Usage: /realty set authority <party> [region]");
            return 0;
        }
        String partyArg = opts.positional.get(0);
        String regionArg = opts.positional.size() > 1 ? opts.positional.get(1) : null;
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        Party authority = sup.resolveParty(source, partyArg, PartyType.ALL);
        if (authority == null) {
            return 0;
        }
        RealtyBackend.SetAuthorityResult result = backend.setAuthority(ref.id(), ref.worldId(), authority);
        switch (result) {
            case RealtyBackend.SetAuthorityResult.Success success -> {
                realty.profiles().redrawRegion(ref.id(), ref.worldId());
                sup.info(source, MessageKeys.SET_AUTHORITY_SUCCESS,
                        Placeholder.unparsed("region", ref.id()),
                        Placeholder.unparsed("authority", realty.partyNames().display(authority)));
            }
            case RealtyBackend.SetAuthorityResult.NoFreeholdContract ignored ->
                    sup.fail(source, MessageKeys.SET_AUTHORITY_NO_FREEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.SetAuthorityResult.UpdateFailed ignored ->
                    sup.fail(source, MessageKeys.SET_AUTHORITY_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
        }
        return 1;
    }

    private int unsetPrice(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.unset.price", "unset region prices")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        route(source, ref, SetRouting.Kind.HOLDER, HolderTest.DISPOSES, "realty.command.unset.price.others",
                opts.now, false, new Party[0],
                (routed, regionId) -> sup.fail(source, MessageKeys.UNSET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    RealtyBackend.UnsetPriceResult result = backend.unsetPrice(ref.id(), ref.worldId(), routed.actor());
                    switch (result) {
                        case RealtyBackend.UnsetPriceResult.Success ignored -> {
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            sup.info(source, MessageKeys.UNSET_PRICE_SUCCESS, Placeholder.unparsed("region", ref.id()));
                        }
                        case RealtyBackend.UnsetPriceResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.UNSET_PRICE_NO_FREEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.UnsetPriceResult.OfferPaymentInProgress ignored ->
                                sup.fail(source, MessageKeys.UNSET_PRICE_OFFER_PAYMENT_IN_PROGRESS, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.UnsetPriceResult.BidPaymentInProgress ignored ->
                                sup.fail(source, MessageKeys.UNSET_PRICE_BID_PAYMENT_IN_PROGRESS, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.UnsetPriceResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.UNSET_NO_PERMISSION, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.UnsetPriceResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.UNSET_PRICE_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                    }
                });
        return 1;
    }

    private int unsetTitleHolder(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.unset.titleholder", "unset titleholders")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        route(source, ref, SetRouting.Kind.HOLDER, HolderTest.DISPOSES, "realty.command.unset.titleholder.others",
                opts.now, false, new Party[0],
                (routed, regionId) -> sup.fail(source, MessageKeys.UNSET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    RealtyBackend.SetTitleHolderResult result = backend.setTitleHolder(ref.id(), ref.worldId(),
                            (Party) null, routed.actor());
                    switch (result) {
                        case RealtyBackend.SetTitleHolderResult.Success ignored -> {
                            if (ref.bounds() != null) {
                                applyTitleOwners(ref.level(), ref.id(), null);
                            }
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            sup.info(source, MessageKeys.UNSET_TITLEHOLDER_SUCCESS, Placeholder.unparsed("region", ref.id()));
                        }
                        case RealtyBackend.SetTitleHolderResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.UNSET_TITLEHOLDER_NO_FREEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.UNSET_NO_PERMISSION, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.NoChange ignored ->
                                sup.fail(source, MessageKeys.UNSET_TITLEHOLDER_NO_TITLEHOLDER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.SaleInPayment ignored ->
                                sup.fail(source, MessageKeys.UNSET_TITLEHOLDER_SALE_IN_PAYMENT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.UNSET_TITLEHOLDER_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                    }
                });
        return 1;
    }

    private int unsetTenant(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.unset.tenant", "unset tenants")) {
            return 0;
        }
        if (sup.backend(source) == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        route(source, ref, SetRouting.Kind.HOLDER, HolderTest.MANAGES, "realty.command.unset.tenant.others",
                opts.now, false, new Party[0],
                (routed, regionId) -> sup.fail(source, MessageKeys.UNSET_NO_PERMISSION, Placeholder.unparsed("region", regionId)),
                routed -> {
                    RealtyBackend backend = realty.backend();
                    RealtyBackend.SetTenantResult result = backend.setTenant(ref.id(), ref.worldId(), null,
                            routed.actor(), routed.vacantOnly());
                    switch (result) {
                        case RealtyBackend.SetTenantResult.Success ignored -> {
                            if (ref.bounds() != null) {
                                RegionOps.syncOwner(ref.level(), ref.id(), null);
                            }
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            sup.info(source, MessageKeys.UNSET_TENANT_SUCCESS, Placeholder.unparsed("region", ref.id()));
                        }
                        case RealtyBackend.SetTenantResult.NoLeaseholdContract ignored ->
                                sup.fail(source, MessageKeys.UNSET_TENANT_NO_LEASEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTenantResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.SET_NOT_LANDLORD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTenantResult.Occupied ignored ->
                                sup.fail(source, MessageKeys.SET_JUST_RENTED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTenantResult.NoChange ignored ->
                                sup.fail(source, MessageKeys.UNSET_TENANT_NO_TENANT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTenantResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.UNSET_TENANT_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                    }
                });
        return 1;
    }

    // =============================================================================================
    // modify
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> modifyNode() {
        return Commands.literal("modify")
                .then(Commands.literal("accept")
                        .executes(ctx -> modifyResolve(ctx, "ACCEPT", ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> modifyResolve(ctx, "ACCEPT", RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("reject")
                        .executes(ctx -> modifyResolve(ctx, "REJECT", ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> modifyResolve(ctx, "REJECT", RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("withdraw")
                        .executes(ctx -> modifyResolve(ctx, "WITHDRAW", ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> modifyResolve(ctx, "WITHDRAW", RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("inbox").executes(this::modifyInbox))
                .then(Commands.literal("outbox").executes(this::modifyOutbox));
    }

    private int modifyResolve(CommandContext<CommandSourceStack> ctx, String action, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.modify." + action.toLowerCase(Locale.ROOT),
                "resolve lease modifications")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                boolean bypass = Permissions.has(source, "realty.command.modify.others");
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                Integer cap = null;
                if (action.equals("ACCEPT") && !bypass && ExtensionCap.of(source) instanceof ExtensionCap.AtMost atMost) {
                    cap = atMost.max();
                }
                RealtyBackend.ResolveModificationResult result = switch (action) {
                    case "ACCEPT" -> backend.acceptModification(ref.id(), ref.worldId(), actor, cap);
                    case "REJECT" -> backend.rejectModification(ref.id(), ref.worldId(), actor);
                    default -> backend.withdrawModification(ref.id(), ref.worldId(), actor);
                };
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.ResolveModificationResult.Success success -> {
                            String key = switch (action) {
                                case "ACCEPT" -> MessageKeys.MODIFY_ACCEPT_SUCCESS;
                                case "REJECT" -> MessageKeys.MODIFY_REJECT_SUCCESS;
                                default -> MessageKeys.MODIFY_WITHDRAW_SUCCESS;
                            };
                            sup.info(source, key, Placeholder.unparsed("region", ref.id()));
                            String resolution = action.equals("ACCEPT") ? "ACCEPTED"
                                    : action.equals("REJECT") ? "REJECTED" : "WITHDRAWN";
                            realty.events().fire(new RealtyEvents.LeaseModificationResolved(ref, resolution,
                                    success.proposerRole(), success.landlord(), success.tenantId()));
                        }
                        case RealtyBackend.ResolveModificationResult.NoLeaseholdContract ignored ->
                                sup.fail(source, MessageKeys.MODIFY_NO_LEASEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ResolveModificationResult.NoPendingProposal ignored ->
                                sup.fail(source, MessageKeys.MODIFY_NO_PENDING_PROPOSAL, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ResolveModificationResult.NotTenantProposal ignored ->
                                sup.fail(source, MessageKeys.MODIFY_NOT_TENANT_PROPOSAL, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ResolveModificationResult.NotAuthorized ignored ->
                                sup.fail(source, action.equals("WITHDRAW") ? MessageKeys.MODIFY_NOT_PROPOSER
                                        : MessageKeys.MODIFY_NOT_LANDLORD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ResolveModificationResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.MODIFY_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ResolveModificationResult.AboveExtensionCap above ->
                                sup.fail(source, MessageKeys.MODIFY_EXTENSIONS_ABOVE_CAP,
                                        Placeholder.unparsed("cap", String.valueOf(above.cap())),
                                        Placeholder.unparsed("proposed", String.valueOf(above.proposed())),
                                        Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.MODIFY_ERROR, failure));
            }
        });
        return 1;
    }

    private Component describeChanges(LeaseholdModificationView view) {
        return LeaseholdChangeSummary.render(messages(), view.newPrice(), view.newDurationSeconds(), view.newMaxExtensions());
    }

    private int modifyInbox(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.modify.inbox", "view modification inbox")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forEveryParty(playerId);
                List<LeaseholdModificationView> views = backend.listModificationsAwaitingLandlord(actor.manages());
                realty.mainThread().execute(() -> {
                    if (views.isEmpty()) {
                        sup.info(source, MessageKeys.MODIFY_INBOX_NONE);
                        return;
                    }
                    Component output = messages().messageFor(MessageKeys.MODIFY_INBOX_HEADER);
                    for (LeaseholdModificationView view : views) {
                        output = output.append(Component.newline()).append(messages().messageFor(
                                MessageKeys.MODIFY_INBOX_ENTRY,
                                Placeholder.unparsed("region", view.worldGuardRegionId()),
                                Placeholder.unparsed("player", realty.partyNames().display(view.proposerId())),
                                Placeholder.component("changes", describeChanges(view))));
                    }
                    sup.info(source, output);
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.MODIFY_ERROR, failure));
            }
        });
        return 1;
    }

    private int modifyOutbox(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.modify.outbox", "view modification outbox")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        realty.executors().dbExec().execute(() -> {
            try {
                List<LeaseholdModificationView> views = backend.listPendingModificationsByProposer(player.getUUID());
                realty.mainThread().execute(() -> {
                    if (views.isEmpty()) {
                        sup.info(source, MessageKeys.MODIFY_OUTBOX_NONE);
                        return;
                    }
                    Component output = messages().messageFor(MessageKeys.MODIFY_OUTBOX_HEADER);
                    for (LeaseholdModificationView view : views) {
                        String statusKey = LeaseholdModificationStatus.ACTIVE.equals(view.status())
                                ? MessageKeys.MODIFY_STATUS_ACTIVE : MessageKeys.MODIFY_STATUS_AWAITING;
                        output = output.append(Component.newline()).append(messages().messageFor(
                                MessageKeys.MODIFY_OUTBOX_ENTRY,
                                Placeholder.unparsed("region", view.worldGuardRegionId()),
                                Placeholder.component("changes", describeChanges(view)),
                                Placeholder.component("status", messages().messageFor(statusKey))));
                    }
                    sup.info(source, output);
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.MODIFY_ERROR, failure));
            }
        });
        return 1;
    }

    // =============================================================================================
    // terminate
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> terminateNode() {
        return Commands.literal("terminate")
                .then(Commands.literal("cancel")
                        .executes(ctx -> terminateCancel(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> terminateCancel(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .executes(ctx -> terminate(ctx, ""))
                .then(RealtyCommandSupport.greedyArg("args")
                        .executes(ctx -> terminate(ctx, RealtyCommandSupport.s(ctx, "args"))));
    }

    private int terminate(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.terminate", "terminate leases")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        boolean immediate = opts.now;
        if (immediate && !Permissions.has(source, "realty.command.terminate.now")) {
            sup.fail(source, MessageKeys.TERMINATE_NOW_NO_PERMISSION);
            return 0;
        }
        UUID playerId = player.getUUID();
        long noticeSeconds = immediate ? 0L : realty.config().settings().terminationNoticeSeconds();
        realty.executors().dbExec().execute(() -> {
            try {
                boolean bypass = Permissions.has(source, "realty.command.terminate.others");
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
                if (lease == null) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.TERMINATE_NO_LEASEHOLD_CONTRACT,
                            Placeholder.unparsed("region", ref.id())));
                    return;
                }
                if (lease.tenantId() == null) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.TERMINATE_NOT_OCCUPIED,
                            Placeholder.unparsed("region", ref.id())));
                    return;
                }
                if (lease.terminationEffectiveDate() != null) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.TERMINATE_ALREADY_TERMINATING,
                            Placeholder.unparsed("region", ref.id())));
                    return;
                }
                String role;
                if (lease.tenantId().equals(playerId)) {
                    role = io.github.md5sha256.realty.api.LeaseholdRoles.TENANT;
                } else if (actor.mayManage(lease.landlord())) {
                    role = io.github.md5sha256.realty.api.LeaseholdRoles.LANDLORD;
                } else {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.TERMINATE_NOT_AUTHORIZED,
                            Placeholder.unparsed("region", ref.id())));
                    return;
                }
                LocalDateTime now = LocalDateTime.now();
                LocalDateTime effectiveEnd = now.plusSeconds(noticeSeconds);
                LocalDateTime currentEnd = lease.endDate() != null ? lease.endDate() : now;
                double charge = 0;
                LocalDateTime newEndDate;
                if (io.github.md5sha256.realty.api.LeaseholdRoles.TENANT.equals(role) && currentEnd.isBefore(effectiveEnd)) {
                    long gapSeconds = Duration.between(currentEnd, effectiveEnd).getSeconds();
                    long duration = lease.durationSeconds();
                    long extensions = (gapSeconds + duration - 1) / duration;
                    charge = extensions * lease.price();
                    newEndDate = currentEnd.plusSeconds(extensions * duration);
                } else {
                    newEndDate = currentEnd.isAfter(effectiveEnd) ? currentEnd : effectiveEnd;
                }
                EconomyService economy = realty.economy();
                if (charge > 0) {
                    if (economy == null || !economy.available()) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.TERMINATE_PAYMENT_FAILED,
                                Placeholder.unparsed("error", "Treasury is not available")));
                        return;
                    }
                    double balance = economy.balance(Party.personal(lease.tenantId()));
                    if (balance < charge) {
                        double finalCharge = charge;
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.TERMINATE_INSUFFICIENT_FUNDS,
                                Placeholder.unparsed("price", CurrencyFormatter.format(finalCharge)),
                                Placeholder.unparsed("balance", CurrencyFormatter.format(balance))));
                        return;
                    }
                    PaymentResult payment = economy.transfer(Party.personal(lease.tenantId()), lease.landlord(), charge,
                            "Lease Termination Notice: " + ref.id(), playerId);
                    if (payment instanceof PaymentResult.Failure failure) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.TERMINATE_PAYMENT_FAILED,
                                Placeholder.unparsed("error", failure.errorMessage())));
                        return;
                    }
                }
                String finalRole = role;
                double finalCharge = charge;
                LocalDateTime finalNewEnd = newEndDate;
                RealtyBackend.TerminateLeaseholdResult result = backend.terminateLease(ref.id(), ref.worldId(),
                        finalNewEnd, effectiveEnd, finalRole);
                realty.mainThread().execute(() -> {
                    if (result instanceof RealtyBackend.TerminateLeaseholdResult.Success) {
                        String date = effectiveEnd.format(io.github.md5sha256.realty.api.DateTimeFormatters.DATE_TIME);
                        if (finalCharge > 0) {
                            sup.info(source, MessageKeys.TERMINATE_SUCCESS_CHARGED,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("date", date),
                                    Placeholder.unparsed("charged", CurrencyFormatter.format(finalCharge)));
                        } else {
                            sup.info(source, MessageKeys.TERMINATE_SUCCESS,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("date", date));
                        }
                        realty.events().fire(new RealtyEvents.LeaseTerminationScheduled(ref, lease.landlord(),
                                lease.tenantId(), finalRole, effectiveEnd, finalCharge));
                    } else {
                        if (finalCharge > 0 && economy != null) {
                            economy.transfer(lease.landlord(), Party.personal(lease.tenantId()), finalCharge,
                                    "Lease Termination Refund: " + ref.id(), playerId);
                        }
                        sup.fail(source, MessageKeys.TERMINATE_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.TERMINATE_ERROR, failure));
            }
        });
        return 1;
    }

    private int terminateCancel(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.terminate", "cancel lease terminations")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                boolean bypass = Permissions.has(source, "realty.command.terminate.others");
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                RealtyBackend.CancelTerminationResult result = backend.cancelTermination(ref.id(), ref.worldId(), actor);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.CancelTerminationResult.Success success -> {
                            sup.info(source, MessageKeys.TERMINATE_CANCEL_SUCCESS, Placeholder.unparsed("region", ref.id()));
                            if (success.deleteMarkRemoved()) {
                                sup.info(source, MessageKeys.TERMINATE_CANCEL_DELETE_MARK,
                                        Placeholder.unparsed("region", ref.id()));
                            }
                            realty.events().fire(new RealtyEvents.LeaseTerminationCancelled(ref, success.landlord(),
                                    success.tenantId(), success.terminatedByRole()));
                        }
                        case RealtyBackend.CancelTerminationResult.NoLeaseholdContract ignored ->
                                sup.fail(source, MessageKeys.TERMINATE_CANCEL_NO_LEASEHOLD_CONTRACT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.CancelTerminationResult.NotTerminating ignored ->
                                sup.fail(source, MessageKeys.TERMINATE_CANCEL_NOT_TERMINATING,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.CancelTerminationResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.TERMINATE_CANCEL_NOT_AUTHORIZED,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.CancelTerminationResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.TERMINATE_CANCEL_UPDATE_FAILED,
                                        Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.TERMINATE_CANCEL_ERROR, failure));
            }
        });
        return 1;
    }

    // =============================================================================================
    // rentable
    // =============================================================================================

    private int rentable(CommandContext<CommandSourceStack> ctx, boolean accepting, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.rentable", "toggle region rentability")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                boolean bypass = Permissions.has(source, "realty.command.rentable.others");
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                RealtyBackend.SetRentableResult result = backend.setRentable(ref.id(), ref.worldId(), actor, accepting);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.SetRentableResult.Success success ->
                                sup.info(source, success.acceptingTenants() ? MessageKeys.RENTABLE_ENABLED
                                                : MessageKeys.RENTABLE_DISABLED,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetRentableResult.NoChange noChange ->
                                sup.info(source, noChange.acceptingTenants() ? MessageKeys.RENTABLE_ALREADY_ENABLED
                                                : MessageKeys.RENTABLE_ALREADY_DISABLED,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetRentableResult.NoLeaseholdContract ignored ->
                                sup.fail(source, MessageKeys.RENTABLE_NO_LEASEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetRentableResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.RENTABLE_NOT_LANDLORD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetRentableResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.RENTABLE_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.RENTABLE_ERROR, failure));
            }
        });
        return 1;
    }

    // =============================================================================================
    // rename / redefine / sync
    // =============================================================================================

    private int rename(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.rename", "rename regions")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        String regionId = RealtyCommandSupport.s(ctx, "region");
        String newName = RealtyCommandSupport.s(ctx, "name");
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionId, true);
        if (ref == null) {
            return 0;
        }
        if (!WorldGuardBridge.isValidId(newName)) {
            sup.fail(source, MessageKeys.RENAME_INVALID_NAME, Placeholder.unparsed("name", newName));
            return 0;
        }
        if (newName.equals(ref.id())) {
            sup.fail(source, MessageKeys.RENAME_SAME_NAME, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        if (WorldGuardBridge.region(ref.level(), newName) != null) {
            sup.fail(source, MessageKeys.RENAME_NAME_TAKEN, Placeholder.unparsed("name", newName));
            return 0;
        }
        if (realty.isCaptureInFlight(ref.id(), ref.worldId())) {
            sup.fail(source, MessageKeys.RENAME_CAPTURE_RUNNING, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        UUID playerId = player == null ? null : player.getUUID();
        boolean bypass = Permissions.has(source, "realty.command.rename.others") || Permissions.isAdmin(source);
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = playerId == null ? ActorContext.console()
                        : realty.actors().forRegion(playerId, bypass, ref);
                RealtyBackend.RenameRegionResult result = backend.renameRegion(ref.id(), newName, ref.worldId(), actor);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.RenameRegionResult.Success success -> {
                            WorldGuardBridge.RenameResult wg = WorldGuardBridge.rename(ref.level(), ref.id(), newName);
                            if (!wg.ok()) {
                                sup.fail(source, MessageKeys.RENAME_WORLDGUARD_SAVE_ERROR,
                                        Placeholder.unparsed("region", newName),
                                        Placeholder.unparsed("error", "WorldGuard rename failed"));
                                return;
                            }
                            realty.captureCooldown().rename(ref.id(), newName, ref.worldId());
                            realty.profiles().redrawRegion(newName, ref.worldId());
                            realty.events().fire(new RealtyEvents.RegionRenamed(ref, ref.id(), newName,
                                    success.tenantId().orElse(null), playerId));
                            sup.info(source, MessageKeys.RENAME_SUCCESS,
                                    Placeholder.unparsed("region", newName),
                                    Placeholder.unparsed("old", ref.id()));
                            if (realty.regionProfiles().hasGroupedProfile(ref.id())) {
                                sup.fail(source, MessageKeys.RENAME_LEFT_GROUPED_PROFILE,
                                        Placeholder.unparsed("old", ref.id()));
                            }
                            if (wg.saveError() != null) {
                                sup.fail(source, MessageKeys.RENAME_WORLDGUARD_SAVE_ERROR,
                                        Placeholder.unparsed("region", newName),
                                        Placeholder.unparsed("error", wg.saveError()));
                            }
                        }
                        case RealtyBackend.RenameRegionResult.NoRegion ignored ->
                                sup.fail(source, MessageKeys.RENAME_NOT_REGISTERED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.RenameRegionResult.NameTaken ignored ->
                                sup.fail(source, MessageKeys.RENAME_NAME_TAKEN, Placeholder.unparsed("name", newName));
                        case RealtyBackend.RenameRegionResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.RENAME_NOT_AUTHORIZED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.RENAME_ERROR, failure));
            }
        });
        return 1;
    }

    private int redefine(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.redefine", "redefine regions")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        String regionId = RealtyCommandSupport.s(ctx, "region");
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionId, true);
        if (ref == null) {
            return 0;
        }
        WorldGuardBridge.RegionBounds old = ref.bounds();
        if (old == null) {
            sup.fail(source, MessageKeys.REDEFINE_UNSUPPORTED_REGION, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        Region selection = RegionOps.worldEditAvailable() ? WorldEditBridge.region(player) : null;
        if (selection == null) {
            sup.fail(source, MessageKeys.REDEFINE_NO_SELECTION);
            return 0;
        }
        final Region chosen = selection;
        if (chosen.getWorld() != null && !chosen.getWorld().equals(NeoForgeAdapter.adapt(player.serverLevel()))) {
            sup.fail(source, MessageKeys.REDEFINE_WRONG_WORLD);
            return 0;
        }
        ProtectedRegion replacement = SubregionSelectionValidator.toProtectedRegion(ref.id(), chosen).orElse(null);
        if (replacement == null) {
            sup.fail(source, MessageKeys.REDEFINE_UNSUPPORTED_SELECTION);
            return 0;
        }
        RegionManager manager = WorldGuardBridge.manager(ref.level());
        ProtectedRegion oldRegion = manager == null ? null : manager.getRegion(ref.id());
        if (oldRegion == null) {
            sup.fail(source, MessageKeys.REDEFINE_NOT_REGISTERED, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        if (!(oldRegion instanceof ProtectedCuboidRegion || oldRegion instanceof ProtectedPolygonalRegion)) {
            sup.fail(source, MessageKeys.REDEFINE_UNSUPPORTED_REGION, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        BlockVector3 newMin = replacement.getMinimumPoint();
        BlockVector3 newMax = replacement.getMaximumPoint();
        boolean sameShape = oldRegion.getClass() == replacement.getClass()
                && old.minX() == newMin.x() && old.minY() == newMin.y() && old.minZ() == newMin.z()
                && old.maxX() == newMax.x() && old.maxY() == newMax.y() && old.maxZ() == newMax.z()
                && (!(oldRegion instanceof ProtectedPolygonalRegion) || oldRegion.getPoints().equals(replacement.getPoints()));
        if (sameShape) {
            sup.fail(source, MessageKeys.REDEFINE_SAME_SHAPE, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        if (realty.isCaptureInFlight(ref.id(), ref.worldId())) {
            sup.fail(source, MessageKeys.REDEFINE_CAPTURE_RUNNING, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        UUID playerId = player.getUUID();
        boolean bypass = Permissions.has(source, "realty.command.redefine.others") || Permissions.isAdmin(source);
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
                FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
                if (lease == null && freehold == null) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.REDEFINE_NOT_REGISTERED,
                            Placeholder.unparsed("region", ref.id())));
                    return;
                }
                boolean subregion = lease != null && old.parentId() != null
                        && backend.getFreeholdContract(old.parentId(), ref.worldId()) != null;
                if (!bypass) {
                    if (!subregion || !actor.mayManage(lease.landlord())) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.REDEFINE_NOT_AUTHORIZED,
                                Placeholder.unparsed("region", ref.id())));
                        return;
                    }
                    if (lease.tenantId() != null) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.REDEFINE_OCCUPIED,
                                Placeholder.unparsed("region", ref.id())));
                        return;
                    }
                }
                UUID occupantId = lease != null && lease.tenantId() != null ? lease.tenantId()
                        : (freehold == null ? null : freehold.titleHolderId());
                realty.mainThread().execute(() -> {
                    long volume = SubregionSelectionValidator.blockVolume(chosen);
                    int minVolume = realty.config().settings().subregionMinVolume();
                    ProtectedRegion parent = oldRegion.getParent();
                    if (parent != null) {
                        if (subregion && volume < minVolume) {
                            sup.fail(source, MessageKeys.REDEFINE_TOO_SMALL,
                                    Placeholder.unparsed("volume", String.valueOf(volume)),
                                    Placeholder.unparsed("min-volume", String.valueOf(minVolume)));
                            return;
                        }
                        if (!SubregionSelectionValidator.regionIsFullyContainedByParent(chosen, parent)) {
                            sup.fail(source, MessageKeys.REDEFINE_OUTSIDE_PARENT,
                                    Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("parent", parent.getId()));
                            return;
                        }
                        ProtectedRegion sibling = SubregionSelectionValidator.overlappingSibling(chosen, parent, manager,
                                ref.id());
                        if (sibling != null) {
                            sup.fail(source, MessageKeys.REDEFINE_OVERLAPS_SIBLING,
                                    Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("sibling", sibling.getId()));
                            return;
                        }
                    }
                    ProtectedRegion childOutside = SubregionSelectionValidator.firstChildOutside(oldRegion, replacement,
                            manager).orElse(null);
                    if (childOutside != null) {
                        sup.fail(source, MessageKeys.REDEFINE_CHILD_OUTSIDE,
                                Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("child", childOutside.getId()));
                        return;
                    }
                    if (realty.isCaptureInFlight(ref.id(), ref.worldId())) {
                        sup.fail(source, MessageKeys.REDEFINE_CAPTURE_RUNNING, Placeholder.unparsed("region", ref.id()));
                        return;
                    }
                    long oldVolume = SubregionSelectionValidator.blockVolume(oldRegion);
                    WorldGuardBridge.RenameResult wg = WorldGuardBridge.redefine(ref.level(), ref.id(), replacement);
                    if (!wg.ok()) {
                        sup.fail(source, MessageKeys.REDEFINE_UNSUPPORTED_REGION, Placeholder.unparsed("region", ref.id()));
                        return;
                    }
                    boolean captureRemoved;
                    try {
                        captureRemoved = backend.deleteSchematic(ref.id(), ref.worldId());
                    } catch (RuntimeException failure) {
                        captureRemoved = false;
                    }
                    realty.profiles().redrawRegion(ref.id(), ref.worldId());
                    realty.events().fire(new RealtyEvents.RegionRedefined(ref, oldVolume, volume, captureRemoved,
                            occupantId, playerId));
                    sup.info(source, MessageKeys.REDEFINE_SUCCESS,
                            Placeholder.unparsed("region", ref.id()),
                            Placeholder.unparsed("old-volume", String.valueOf(oldVolume)),
                            Placeholder.unparsed("new-volume", String.valueOf(volume)));
                    if (captureRemoved) {
                        sup.info(source, MessageKeys.REDEFINE_CAPTURE_REMOVED, Placeholder.unparsed("region", ref.id()));
                    }
                    if (wg.saveError() != null) {
                        sup.fail(source, MessageKeys.REDEFINE_WORLDGUARD_SAVE_ERROR,
                                Placeholder.unparsed("region", ref.id()),
                                Placeholder.unparsed("error", wg.saveError()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.REDEFINE_ERROR, failure));
            }
        });
        return 1;
    }

    private int[] selectionBox(ServerPlayer player) {
        if (RegionOps.worldEditAvailable()) {
            try {
                WorldEditBridge.Selection selection = WorldEditBridge.selection(player);
                if (selection != null) {
                    return new int[]{selection.minX(), selection.minY(), selection.minZ(),
                            selection.maxX(), selection.maxY(), selection.maxZ()};
                }
            } catch (Throwable ignored) {
                // fall through
            }
        }
        int size = Math.max(1, realty.config().regions().fallbackBoxSize());
        int half = size / 2;
        var pos = player.blockPosition();
        int minX = pos.getX() - half;
        int minZ = pos.getZ() - half;
        int minY = Math.max(player.serverLevel().getMinBuildHeight(), pos.getY());
        int maxY = Math.min(player.serverLevel().getMaxBuildHeight() - 1, minY + size - 1);
        return new int[]{minX, minY, minZ, minX + size - 1, maxY, minZ + size - 1};
    }

    private int sync(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.sync", "sync plot access")) {
            return 0;
        }
        sup.info(source, MessageKeys.SYNC_STARTED);
        realty.plotAccess().syncAllAsync(report -> {
            sup.info(source, MessageKeys.SYNC_FINISHED,
                    Placeholder.unparsed("checked", String.valueOf(report.checked())),
                    Placeholder.unparsed("changed", String.valueOf(report.changed())));
            report.problems().stream().sorted().forEach(problem ->
                    sup.fail(source, MessageKeys.SYNC_PROBLEM, Placeholder.unparsed("problem", problem)));
        });
        return 1;
    }

    // =============================================================================================
    // group
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> groupNode() {
        return Commands.literal("group")
                .then(Commands.literal("map")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> groupMap(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("unmap")
                        .then(RealtyCommandSupport.wordArg("group").executes(this::groupUnmap)))
                .then(Commands.literal("list").executes(this::groupList));
    }

    private int groupMap(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.group", "manage group accounts")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        List<String> tokens = RealtyCommandSupport.tokenize(rawArgs);
        if (tokens.size() < 2) {
            sup.plainFail(source, "Usage: /realty group map <group> <account>");
            return 0;
        }
        String groupName = tokens.get(0);
        String accountArg = String.join(" ", tokens.subList(1, tokens.size()));
        Party party = sup.resolveParty(source, accountArg, PartyType.ACCOUNTS);
        if (party == null) {
            return 0;
        }
        if (!(party instanceof Party.Account account)) {
            sup.fail(source, MessageKeys.COMMON_ERROR,
                    Placeholder.unparsed("error", "The group's account must be a Treasury account."));
            return 0;
        }
        RealtyBackend.MapGroupResult result = backend.mapGroup(groupName, account);
        switch (result) {
            case RealtyBackend.MapGroupResult.Created created -> groupMapped(source, created.group());
            case RealtyBackend.MapGroupResult.Changed changed -> groupMapped(source, changed.current());
            case RealtyBackend.MapGroupResult.NoChange noChange -> groupMapped(source, noChange.group());
            case RealtyBackend.MapGroupResult.MoneyMoving moving -> sup.fail(source, MessageKeys.GROUP_MONEY_MOVING,
                    Placeholder.unparsed("group", moving.group().groupName()),
                    Placeholder.unparsed("account", realty.partyNames().accountName(moving.group().accountId())),
                    Placeholder.unparsed("count", String.valueOf(moving.count())));
        }
        return 1;
    }

    private void groupMapped(CommandSourceStack source, Party.Group group) {
        sup.info(source, MessageKeys.GROUP_MAPPED,
                Placeholder.unparsed("group", group.groupName()),
                Placeholder.unparsed("account", realty.partyNames().display(
                        Party.account(group.accountId(), group.accountKind()))));
    }

    private int groupUnmap(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.group", "manage group accounts")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        String groupName = RealtyCommandSupport.s(ctx, "group");
        RealtyBackend.UnmapGroupResult result = backend.unmapGroup(groupName);
        switch (result) {
            case RealtyBackend.UnmapGroupResult.Success success ->
                    sup.info(source, MessageKeys.GROUP_UNMAPPED,
                            Placeholder.unparsed("group", success.group().groupName()));
            case RealtyBackend.UnmapGroupResult.NotMapped ignored ->
                    sup.fail(source, MessageKeys.GROUP_NOT_MAPPED, Placeholder.unparsed("group", groupName));
            case RealtyBackend.UnmapGroupResult.StillInUse inUse ->
                    sup.fail(source, MessageKeys.GROUP_STILL_IN_USE,
                            Placeholder.unparsed("group", groupName.toLowerCase(Locale.ROOT)),
                            Placeholder.unparsed("contracts", String.valueOf(inUse.contractCount())),
                            Placeholder.unparsed("history", String.valueOf(inUse.historyCount())));
        }
        return 1;
    }

    private int groupList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.group", "manage group accounts")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        List<GroupMapping> mappings = backend.listGroupMappings();
        if (mappings.isEmpty()) {
            sup.info(source, MessageKeys.GROUP_LIST_EMPTY);
            return 1;
        }
        for (GroupMapping mapping : mappings) {
            sup.info(source, MessageKeys.GROUP_LIST_ENTRY,
                    Placeholder.unparsed("group", mapping.group().groupName()),
                    Placeholder.unparsed("account", realty.partyNames().display(
                            Party.account(mapping.group().accountId(), mapping.group().accountKind()))),
                    Placeholder.unparsed("contracts", String.valueOf(mapping.contractCount())));
        }
        return 1;
    }

    // =============================================================================================
    // fee
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> feeNode() {
        return Commands.literal("fee")
                .then(Commands.literal("set")
                        .then(Commands.argument("percent", DoubleArgumentType.doubleArg(0, 100))
                                .then(Commands.argument("side", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .suggests((ctx, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                                List.of("buyer", "seller"), b))
                                        .executes(ctx -> feeSet(ctx, RealtyCommandSupport.d(ctx, "percent"),
                                                RealtyCommandSupport.s(ctx, "side"), ""))
                                        .then(RealtyCommandSupport.greedyArg("args")
                                                .executes(ctx -> feeSet(ctx, RealtyCommandSupport.d(ctx, "percent"),
                                                        RealtyCommandSupport.s(ctx, "side"),
                                                        RealtyCommandSupport.s(ctx, "args")))))))
                .then(Commands.literal("remove")
                        .executes(ctx -> feeRemove(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> feeRemove(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("list")
                        .executes(ctx -> feeList(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> feeList(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("approve")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> feeResolve(ctx, true, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("reject")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> feeResolve(ctx, false, RealtyCommandSupport.s(ctx, "args")))));
    }

    private int feeSet(CommandContext<CommandSourceStack> ctx, double percent, String sideArg, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.fee.set", "set fees")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        FeeSide side;
        try {
            side = FeeSide.valueOf(sideArg.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            sup.fail(source, MessageKeys.COMMON_ERROR,
                    Placeholder.unparsed("error", "Side must be buyer or seller."));
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, false, ref);
                RealtyBackend.SetFeeResult result = backend.setFee(ref.id(), ref.worldId(), actor, percent, side,
                        opts.authority);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.SetFeeResult.Success success -> {
                            String recipient = realty.partyNames().display(success.recipient());
                            sup.info(source, success.needsApproval() ? MessageKeys.FEE_SET_AWAITING_APPROVAL : MessageKeys.FEE_SET,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("percent", FeeQuoteFormatter.percent(percent)),
                                    Placeholder.unparsed("side", side.name().toLowerCase(Locale.ROOT)),
                                    Placeholder.unparsed("recipient", recipient));
                            if (success.needsApproval()) {
                                FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
                                if (freehold != null) {
                                    Party seller = freehold.titleHolderParty() != null ? freehold.titleHolderParty()
                                            : freehold.authority();
                                    realty.notifications().notifyParty(seller, ref,
                                            MessageKeys.NOTIFICATION_FEE_AWAITING_APPROVAL,
                                            Placeholder.unparsed("player", player.getName().getString()),
                                            Placeholder.unparsed("percent", FeeQuoteFormatter.percent(percent)),
                                            Placeholder.unparsed("region", ref.id()),
                                            Placeholder.unparsed("recipient", recipient));
                                }
                            }
                        }
                        case RealtyBackend.SetFeeResult.NoFreehold ignored ->
                                sup.fail(source, MessageKeys.FEE_NO_FREEHOLD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetFeeResult.NotAllowed ignored ->
                                sup.fail(source, MessageKeys.FEE_NOT_ALLOWED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetFeeResult.NotAuthorityManager ignored ->
                                sup.fail(source, MessageKeys.FEE_NOT_AUTHORITY_MANAGER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetFeeResult.NoChange ignored ->
                                sup.fail(source, MessageKeys.FEE_NO_CHANGE, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetFeeResult.Cancelled ignored ->
                                sup.fail(source, MessageKeys.COMMON_ACTION_CANCELLED);
                        case RealtyBackend.SetFeeResult.SaleOpen ignored ->
                                sup.fail(source, MessageKeys.FEE_SALE_OPEN, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.FEE_ERROR, failure));
            }
        });
        return 1;
    }

    private int feeRemove(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.fee.remove", "remove fees")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, false, ref);
                RealtyBackend.RemoveFeeResult result = backend.removeFee(ref.id(), ref.worldId(), actor, opts.authority);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.RemoveFeeResult.Success ignored ->
                                sup.info(source, MessageKeys.FEE_REMOVED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.RemoveFeeResult.NoFreehold ignored ->
                                sup.fail(source, MessageKeys.FEE_NO_FREEHOLD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.RemoveFeeResult.NoFee ignored ->
                                sup.fail(source, MessageKeys.FEE_NO_FEE, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.RemoveFeeResult.NotAuthorityManager ignored ->
                                sup.fail(source, MessageKeys.FEE_NOT_AUTHORITY_MANAGER, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.FEE_ERROR, failure));
            }
        });
        return 1;
    }

    private int feeList(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.fee.list", "list fees")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
        if (freehold == null) {
            sup.fail(source, MessageKeys.FEE_NO_FREEHOLD, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        List<RealtyBackend.FeeListing> fees = backend.listFees(ref.id(), ref.worldId());
        if (fees.isEmpty()) {
            sup.fail(source, MessageKeys.FEE_LIST_EMPTY, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        Component output = messages().messageFor(MessageKeys.FEE_LIST_HEADER, Placeholder.unparsed("region", ref.id()));
        for (RealtyBackend.FeeListing fee : fees) {
            Party recipient = fee.recipient() != null ? fee.recipient() : freehold.authority();
            output = output.append(Component.newline()).append(messages().messageFor(
                    fee.approved() ? MessageKeys.FEE_LIST_ENTRY : MessageKeys.FEE_LIST_ENTRY_PENDING,
                    Placeholder.unparsed("source", fee.source()),
                    Placeholder.unparsed("rate", fee.rate()),
                    Placeholder.unparsed("side", fee.side().name().toLowerCase(Locale.ROOT)),
                    Placeholder.unparsed("recipient", realty.partyNames().display(recipient))));
        }
        sup.info(source, output);
        return 1;
    }

    private int feeResolve(CommandContext<CommandSourceStack> ctx, boolean approve, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, approve ? "realty.command.fee.approve" : "realty.command.fee.reject",
                approve ? "approve fees" : "reject fees")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        List<String> tokens = RealtyCommandSupport.tokenize(rawArgs);
        if (tokens.isEmpty()) {
            sup.plainFail(source, "Usage: /realty fee " + (approve ? "approve" : "reject") + " <recipient> [region]");
            return 0;
        }
        String recipientArg = tokens.get(0);
        String regionArg = tokens.size() > 1 ? tokens.get(1) : null;
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        Party recipient = sup.resolveParty(source, recipientArg, PartyType.ALL);
        if (recipient == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, false, ref);
                RealtyBackend.ResolveFeeResult result = approve
                        ? backend.approveFee(ref.id(), ref.worldId(), actor, recipient)
                        : backend.rejectFee(ref.id(), ref.worldId(), actor, recipient);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.ResolveFeeResult.Success success ->
                                sup.info(source, approve ? MessageKeys.FEE_APPROVED : MessageKeys.FEE_REJECTED,
                                        Placeholder.unparsed("percent", FeeQuoteFormatter.percent(success.percent())),
                                        Placeholder.unparsed("recipient", realty.partyNames().display(recipient)),
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ResolveFeeResult.NoFreehold ignored ->
                                sup.fail(source, MessageKeys.FEE_NO_FREEHOLD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ResolveFeeResult.NotSeller ignored ->
                                sup.fail(source, MessageKeys.FEE_NOT_SELLER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ResolveFeeResult.NoPendingFee ignored ->
                                sup.fail(source, MessageKeys.FEE_NO_PENDING_FEE,
                                        Placeholder.unparsed("recipient", realty.partyNames().display(recipient)),
                                        Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.FEE_ERROR, failure));
            }
        });
        return 1;
    }

    // =============================================================================================
    // levy
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> levyNode() {
        return Commands.literal("levy")
                .then(Commands.literal("set")
                        .then(Commands.argument("levy", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> levyChange(ctx, RealtyCommandSupport.s(ctx, "levy"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> levyChange(ctx, RealtyCommandSupport.s(ctx, "levy"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("clear")
                        .executes(ctx -> levyChange(ctx, null, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> levyChange(ctx, null, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("list").executes(this::levyList));
    }

    private int levyChange(CommandContext<CommandSourceStack> ctx, @Nullable String levyName, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, levyName == null ? "realty.command.levy.clear" : "realty.command.levy.set",
                levyName == null ? "clear levies" : "set levies")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        if (!opts.authority) {
            sup.fail(source, MessageKeys.LEVY_NEEDS_AUTHORITY);
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
                if (freehold == null) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.LEVY_NO_FREEHOLD,
                            Placeholder.unparsed("region", ref.id())));
                    return;
                }
                Party authority = freehold.authority();
                boolean bypass = Permissions.has(source, "realty.command.levy.bypass");
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                RealtyBackend.SetLevyResult result;
                if (opts.all) {
                    result = levyName != null ? backend.setAuthorityLevy(authority, actor, levyName)
                            : backend.clearAuthorityLevy(authority, actor);
                } else {
                    result = levyName != null ? backend.setRegionLevy(ref.id(), ref.worldId(), actor, levyName)
                            : backend.clearRegionLevy(ref.id(), ref.worldId(), actor);
                }
                realty.mainThread().execute(() -> {
                    String levy = levyName != null ? levyName : "";
                    String authorityName = realty.partyNames().display(authority);
                    switch (result) {
                        case RealtyBackend.SetLevyResult.Success success -> {
                            String key = levyName != null
                                    ? (opts.all ? MessageKeys.LEVY_SET_ALL : MessageKeys.LEVY_SET)
                                    : (opts.all ? MessageKeys.LEVY_CLEARED_ALL : MessageKeys.LEVY_CLEARED);
                            sup.info(source, key,
                                    Placeholder.unparsed("levy", levy),
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("authority", authorityName));
                            if (success.pinned() > 0) {
                                sup.info(source, success.pinned() == 1 ? MessageKeys.LEVY_PINNED_ONE : MessageKeys.LEVY_PINNED,
                                        Placeholder.unparsed("count", String.valueOf(success.pinned())));
                            }
                        }
                        case RealtyBackend.SetLevyResult.NoFreehold ignored ->
                                sup.fail(source, MessageKeys.LEVY_NO_FREEHOLD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetLevyResult.NotAuthorityManager ignored ->
                                sup.fail(source, MessageKeys.LEVY_NOT_AUTHORITY_MANAGER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetLevyResult.UnknownLevy ignored ->
                                sup.fail(source, MessageKeys.LEVY_UNKNOWN, Placeholder.unparsed("levy", levy));
                        case RealtyBackend.SetLevyResult.WrongAuthorityKind ignored ->
                                sup.fail(source, MessageKeys.LEVY_WRONG_AUTHORITY_KIND, Placeholder.unparsed("levy", levy));
                        case RealtyBackend.SetLevyResult.NoChange ignored -> sup.fail(source, MessageKeys.LEVY_NO_CHANGE);
                        case RealtyBackend.SetLevyResult.Cancelled ignored -> sup.fail(source, MessageKeys.COMMON_ACTION_CANCELLED);
                        case RealtyBackend.SetLevyResult.SaleOpen saleOpen -> {
                            if (opts.all) {
                                sup.fail(source, MessageKeys.LEVY_AUTHORITY_SALE_OPEN_UNPINNABLE,
                                        Placeholder.unparsed("count", String.valueOf(saleOpen.plots())));
                            } else {
                                sup.fail(source, MessageKeys.LEVY_SALE_OPEN, Placeholder.unparsed("region", ref.id()));
                            }
                        }
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.LEVY_ERROR, failure));
            }
        });
        return 1;
    }

    private int levyList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.levy.list", "list levies")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        List<LevyDefinition> levies = backend.listLevies();
        if (levies.isEmpty()) {
            sup.info(source, MessageKeys.LEVY_LIST_EMPTY);
            return 1;
        }
        Component output = messages().messageFor(MessageKeys.LEVY_LIST_HEADER);
        for (LevyDefinition levy : levies) {
            output = output.append(Component.newline()).append(messages().messageFor(MessageKeys.LEVY_LIST_ENTRY,
                    Placeholder.unparsed("levy", levy.name()),
                    Placeholder.unparsed("side", levy.paidBy().name().toLowerCase(Locale.ROOT)),
                    Placeholder.unparsed("rate", rateRange(levy)),
                    Placeholder.unparsed("state", levy.enabled() ? "enabled" : "disabled"),
                    Placeholder.unparsed("default", levy.isDefault() ? " (default)" : "")));
        }
        sup.info(source, output);
        return 1;
    }

    private static String rateRange(LevyDefinition levy) {
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (LevyRule rule : levy.rules()) {
            for (LevyTier tier : rule.tiers()) {
                min = Math.min(min, tier.percent());
                max = Math.max(max, tier.percent());
            }
        }
        if (min > max) {
            return "no rate";
        }
        if (Double.compare(min, max) == 0) {
            return FeeQuoteFormatter.percent(min) + "%";
        }
        return FeeQuoteFormatter.percent(min) + "-" + FeeQuoteFormatter.percent(max) + "% by plots held";
    }

    // =============================================================================================
    // shared helpers
    // =============================================================================================

    private MessageContainer messages() {
        return realty.messages();
    }

    private void applyTitleOwners(ServerLevel level, String regionId, @Nullable Party titleHolder) {
        if (!RegionOps.worldGuardAvailable() || WorldGuardBridge.regionOrNull(level, regionId) == null) {
            return;
        }
        try {
            if (titleHolder == null) {
                WorldGuardBridge.setOwners(level, regionId, Set.of(), Set.of());
                WorldGuardBridge.setMembers(level, regionId, Set.of(), Set.of());
                return;
            }
            switch (titleHolder) {
                case Party.Personal personal -> {
                    WorldGuardBridge.setOwners(level, regionId, Set.of(personal.playerUuid()), Set.of());
                    WorldGuardBridge.setMembers(level, regionId, Set.of(), Set.of());
                }
                case Party.Group group -> {
                    WorldGuardBridge.setOwners(level, regionId, Set.of(), Set.of(group.groupName()));
                    WorldGuardBridge.setMembers(level, regionId, Set.of(), Set.of());
                }
                case Party.Account account -> {
                    TreasuryApi treasury = realty.treasury();
                    Set<UUID> players = new HashSet<>();
                    if (treasury != null) {
                        try {
                            var row = treasury.getAccountById(account.accountId());
                            if (row != null && !row.isArchived()) {
                                for (var member : treasury.getMembers(account.accountId())) {
                                    players.add(member.getMemberUuid());
                                }
                                for (var authorizer : treasury.getAuthorizers(account.accountId())) {
                                    players.add(authorizer.getMemberUuid());
                                }
                            }
                        } catch (RuntimeException failure) {
                            realty.logger().log(java.util.logging.Level.WARNING,
                                    "Could not read the people of account #" + account.accountId()
                                            + " for region '" + regionId + "'", failure);
                        }
                    }
                    WorldGuardBridge.setOwners(level, regionId, players, Set.of());
                    WorldGuardBridge.setMembers(level, regionId, Set.of(), Set.of());
                }
            }
        } catch (Throwable failure) {
            realty.logger().log(java.util.logging.Level.WARNING,
                    "Could not update WorldGuard owners for region '" + regionId + "'", failure);
        }
    }

    private void updateChildLandlords(ServerLevel level, String parentId, RealtyBackend backend, Party newLandlord) {
        if (!RegionOps.worldGuardAvailable()) {
            return;
        }
        try {
            List<String> children = WorldGuardBridge.childRegionIds(level, parentId);
            if (!children.isEmpty()) {
                backend.updateSubregionLandlords(children, RegionOps.worldId(level), newLandlord);
            }
        } catch (Throwable failure) {
            realty.logger().log(java.util.logging.Level.WARNING,
                    "Could not update subregion landlords for '" + parentId + "'", failure);
        }
    }
}
