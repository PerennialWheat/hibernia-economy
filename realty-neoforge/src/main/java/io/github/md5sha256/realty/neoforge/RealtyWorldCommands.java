package io.github.md5sha256.realty.neoforge;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.extension.platform.Capability;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.ActorContext;
import io.github.md5sha256.realty.api.LeaseholdRoles;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.command.util.SubregionSelectionValidator;
import io.github.md5sha256.realty.database.SqlSessionWrapper;
import io.github.md5sha256.realty.database.entity.FreeholdContractEntity;
import io.github.md5sha256.realty.database.entity.LeaseholdContractEntity;
import io.github.md5sha256.realty.database.entity.RealtySignEntity;
import io.github.md5sha256.realty.event.RealtyEvents;
import io.github.md5sha256.realty.localisation.MessageKeys;
import io.github.md5sha256.realty.schematic.CaptureCooldown;
import io.github.md5sha256.realty.schematic.CaptureEncoding;
import io.github.md5sha256.realty.schematic.Occlusion;
import io.github.md5sha256.realty.schematic.TickSlicedCopy;
import io.github.md5sha256.realty.settings.ConfigRegionTag;
import io.github.md5sha256.realty.settings.Settings;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * World-facing feature groups attached to {@code /realty}: tags, cleanup, signs, schematics and
 * subregions (wand selection, creation, scheduled deletion, redefinition).
 */
final class RealtyWorldCommands {

    private final Realty realty;
    private final RealtyCommandSupport sup;

    RealtyWorldCommands(@NotNull Realty realty, @NotNull RealtyCommandSupport sup) {
        this.realty = realty;
        this.sup = sup;
    }

    void attach(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(tagNode());
        root.then(Commands.literal("cleanup")
                .then(Commands.literal("tags").executes(this::cleanupTags)));
        root.then(signNode());
        root.then(Commands.literal("schematic")
                .then(Commands.literal("capture")
                        .executes(ctx -> schematicCapture(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> schematicCapture(ctx, RealtyCommandSupport.s(ctx, "args"))))));
        root.then(subregionNode());
    }

    // =============================================================================================
    // tags
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> tagNode() {
        return Commands.literal("tag")
                .then(Commands.literal("add")
                        .then(Commands.argument("tag", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> tagAdd(ctx, RealtyCommandSupport.s(ctx, "tag"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> tagAdd(ctx, RealtyCommandSupport.s(ctx, "tag"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("tag", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> tagRemove(ctx, RealtyCommandSupport.s(ctx, "tag"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> tagRemove(ctx, RealtyCommandSupport.s(ctx, "tag"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("clear")
                        .executes(ctx -> tagClear(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> tagClear(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("list").executes(this::tagList));
    }

    private boolean tagAllowed(CommandSourceStack source, ConfigRegionTag tag) {
        if (tag.permission() == null) {
            return true;
        }
        return Permissions.hasWithDefault(source, tag.permission().node(), tag.permission().permissionDefault());
    }

    private @Nullable RegionOps.RegionRef tagRegion(CommandSourceStack source, @Nullable String regionArg) {
        return sup.resolveRegion(source, regionArg == null || regionArg.isBlank() ? null : regionArg, false);
    }

    private int tagAdd(CommandContext<CommandSourceStack> ctx, String tagId, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.tag.add", "tag regions")) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = tagRegion(source, opts.region());
        if (ref == null) {
            return 0;
        }
        ConfigRegionTag tag = realty.config().realtyTags().get(tagId);
        if (tag == null) {
            sup.fail(source, MessageKeys.TAG_UNKNOWN, Placeholder.unparsed("tag", tagId));
            return 0;
        }
        if (!tagAllowed(source, tag)) {
            sup.fail(source, MessageKeys.COMMON_NO_PERMISSION);
            return 0;
        }
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            if (session.realtyRegionMapper().selectByWorldGuardRegion(ref.id(), ref.worldId()) == null) {
                sup.fail(source, MessageKeys.TAG_ADD_NOT_REGISTERED, Placeholder.unparsed("region", ref.id()));
                return 0;
            }
            if (session.regionTagMapper().exists(tagId, ref.id(), ref.worldId())) {
                sup.fail(source, MessageKeys.TAG_ADD_ALREADY_TAGGED,
                        Placeholder.unparsed("tag", tagId), Placeholder.unparsed("region", ref.id()));
                return 0;
            }
            int inserted = session.regionTagMapper().insert(tagId, ref.id(), ref.worldId());
            if (inserted > 0) {
                sup.info(source, MessageKeys.TAG_ADD_SUCCESS,
                        Placeholder.unparsed("tag", tagId), Placeholder.unparsed("region", ref.id()));
                realty.profiles().redrawRegion(ref.id(), ref.worldId());
            } else {
                sup.fail(source, MessageKeys.TAG_ADD_FAILED,
                        Placeholder.unparsed("tag", tagId), Placeholder.unparsed("region", ref.id()));
            }
        } catch (RuntimeException failure) {
            sup.failError(source, MessageKeys.TAG_ERROR, failure);
        }
        return 1;
    }

    private int tagRemove(CommandContext<CommandSourceStack> ctx, String tagId, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.tag.remove", "untag regions")) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = tagRegion(source, opts.region());
        if (ref == null) {
            return 0;
        }
        ConfigRegionTag tag = realty.config().realtyTags().get(tagId);
        if (tag == null) {
            sup.fail(source, MessageKeys.TAG_UNKNOWN, Placeholder.unparsed("tag", tagId));
            return 0;
        }
        if (!tagAllowed(source, tag)) {
            sup.fail(source, MessageKeys.COMMON_NO_PERMISSION);
            return 0;
        }
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            int deleted = session.regionTagMapper().deleteByTagAndRegion(tagId, ref.id(), ref.worldId());
            if (deleted > 0) {
                sup.info(source, MessageKeys.TAG_REMOVE_SUCCESS,
                        Placeholder.unparsed("tag", tagId), Placeholder.unparsed("region", ref.id()));
                realty.profiles().redrawRegion(ref.id(), ref.worldId());
            } else {
                sup.fail(source, MessageKeys.TAG_REMOVE_NOT_FOUND,
                        Placeholder.unparsed("tag", tagId), Placeholder.unparsed("region", ref.id()));
            }
        } catch (RuntimeException failure) {
            sup.failError(source, MessageKeys.TAG_ERROR, failure);
        }
        return 1;
    }

    private int tagClear(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.tag.clear", "clear region tags")) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = tagRegion(source, opts.region());
        if (ref == null) {
            return 0;
        }
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            int deleted = session.regionTagMapper().deleteByRegionId(ref.id(), ref.worldId());
            if (deleted > 0) {
                sup.info(source, MessageKeys.TAG_CLEAR_SUCCESS,
                        Placeholder.unparsed("count", String.valueOf(deleted)),
                        Placeholder.unparsed("region", ref.id()));
            } else {
                sup.fail(source, MessageKeys.TAG_CLEAR_NONE, Placeholder.unparsed("region", ref.id()));
            }
        } catch (RuntimeException failure) {
            sup.failError(source, MessageKeys.TAG_ERROR, failure);
        }
        return 1;
    }

    private int tagList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.tag.list", "list tags")) {
            return 0;
        }
        List<ConfigRegionTag> permitted = realty.config().realtyTags().values().stream()
                .filter(tag -> tagAllowed(source, tag)).toList();
        if (permitted.isEmpty()) {
            sup.info(source, MessageKeys.TAG_LIST_NONE);
            return 1;
        }
        Component output = realty.messages().messageFor(MessageKeys.TAG_LIST_HEADER);
        for (ConfigRegionTag tag : permitted) {
            output = output.append(Component.newline()).append(realty.messages().messageFor(MessageKeys.TAG_LIST_ENTRY,
                    Placeholder.unparsed("tag", tag.tagId()),
                    Placeholder.component("display", tag.tagDisplayName())));
        }
        sup.info(source, output);
        return 1;
    }

    private int cleanupTags(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.cleanup.tags", "clean up tags")) {
            return 0;
        }
        Set<String> configTagIds = realty.config().realtyTags().tagIds();
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            int deleted = configTagIds.isEmpty()
                    ? session.regionTagMapper().deleteAll()
                    : session.regionTagMapper().deleteByTagIdNotIn(configTagIds);
            if (deleted == 0) {
                sup.info(source, MessageKeys.CLEANUP_TAGS_NONE);
            } else {
                sup.info(source, MessageKeys.CLEANUP_TAGS_SUCCESS, Placeholder.unparsed("count", String.valueOf(deleted)));
            }
        } catch (RuntimeException failure) {
            sup.failError(source, MessageKeys.CLEANUP_TAGS_ERROR, failure);
        }
        return 1;
    }

    // =============================================================================================
    // signs
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> signNode() {
        return Commands.literal("sign")
                .then(Commands.literal("place")
                        .then(Commands.argument("region", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> signPlace(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(Commands.literal("remove").executes(this::signRemove))
                .then(Commands.literal("list")
                        .executes(ctx -> signList(ctx, null))
                        .then(Commands.argument("region", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> signList(ctx, RealtyCommandSupport.s(ctx, "region")))));
    }

    private int signPlace(CommandContext<CommandSourceStack> ctx, String regionArg) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.sign.place", "place Realty signs")) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, true);
        if (ref == null) {
            return 0;
        }
        BlockPos target = targetBlock(player);
        if (target == null || !(player.serverLevel().getBlockEntity(target) instanceof SignBlockEntity)) {
            sup.fail(source, MessageKeys.SIGN_PLACE_NOT_A_SIGN);
            return 0;
        }
        boolean bypass = Permissions.has(source, "realty.command.sign.place.bypass");
        if (!bypass) {
            LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
            ActorContext actor = realty.actors().forRegion(player.getUUID(), false, ref);
            if (lease == null || !actor.mayManage(lease.landlord())) {
                sup.fail(source, MessageKeys.SIGN_PLACE_NOT_LANDLORD, Placeholder.unparsed("region", ref.id()));
                return 0;
            }
            // The sign must sit somewhere the player may build (region owner/member or outside any region).
            if (RegionOps.worldGuardAvailable() && !WorldGuardBridge.isOwnerOrInherited(ref.level(), ref.id(),
                    player.getUUID()) && !WorldGuardBridge.hasPlayer(ref.level(), ref.id(), player.getUUID())) {
                sup.fail(source, MessageKeys.SIGN_PLACE_NO_BUILD_ACCESS);
                return 0;
            }
        }
        UUID signWorldId = RegionOps.worldId(player.serverLevel());
        if (realty.signs().signAt(signWorldId, target.getX(), target.getY(), target.getZ()) != null) {
            sup.fail(source, MessageKeys.SIGN_PLACE_ALREADY_REGISTERED, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        boolean placed = realty.signs().placeSign(ref.id(), ref.worldId(), player.serverLevel(),
                target.getX(), target.getY(), target.getZ());
        if (placed) {
            sup.info(source, MessageKeys.SIGN_PLACE_SUCCESS, Placeholder.unparsed("region", ref.id()));
        } else {
            sup.fail(source, MessageKeys.SIGN_PLACE_NOT_REGISTERED, Placeholder.unparsed("region", ref.id()));
        }
        return 1;
    }

    private int signRemove(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.sign.remove", "remove Realty signs")) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        BlockPos target = targetBlock(player);
        if (target == null || !(player.serverLevel().getBlockEntity(target) instanceof SignBlockEntity)) {
            sup.fail(source, MessageKeys.SIGN_REMOVE_NOT_A_SIGN);
            return 0;
        }
        UUID signWorldId = RegionOps.worldId(player.serverLevel());
        if (realty.signs().signAt(signWorldId, target.getX(), target.getY(), target.getZ()) == null) {
            sup.fail(source, MessageKeys.SIGN_REMOVE_NOT_REGISTERED);
            return 0;
        }
        if (realty.signs().removeSign(signWorldId, target.getX(), target.getY(), target.getZ())) {
            sup.info(source, MessageKeys.SIGN_REMOVE_SUCCESS);
        } else {
            sup.fail(source, MessageKeys.SIGN_REMOVE_ERROR, Placeholder.unparsed("error", "Sign row was not removed."));
        }
        return 1;
    }

    private int signList(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.sign.list", "list Realty signs")) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        List<RealtySignEntity> signs = realty.signs().listSigns(ref.id(), ref.worldId());
        if (signs.isEmpty()) {
            sup.fail(source, MessageKeys.SIGN_LIST_NO_SIGNS, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        sup.info(source, MessageKeys.SIGN_LIST_HEADER, Placeholder.unparsed("region", ref.id()));
        for (RealtySignEntity sign : signs) {
            ServerLevel level = realty.currentServer() == null ? null
                    : RegionOps.levelForWorldId(realty.currentServer(), sign.worldId());
            String worldName = level != null ? level.dimension().location().toString() : sign.worldId().toString();
            sup.info(source, MessageKeys.SIGN_LIST_ENTRY,
                    Placeholder.unparsed("world", worldName),
                    Placeholder.unparsed("x", String.valueOf(sign.blockX())),
                    Placeholder.unparsed("y", String.valueOf(sign.blockY())),
                    Placeholder.unparsed("z", String.valueOf(sign.blockZ())));
        }
        return 1;
    }

    private static @Nullable BlockPos targetBlock(ServerPlayer player) {
        HitResult hit = player.pick(5.0, 1.0F, false);
        if (!(hit instanceof BlockHitResult blockHit)) {
            return null;
        }
        return blockHit.getBlockPos();
    }

    // =============================================================================================
    // schematics
    // =============================================================================================

    private int schematicCapture(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.schematic.capture", "capture region schematics")) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        if (!RegionOps.worldEditAvailable()) {
            sup.fail(source, MessageKeys.SCHEMATIC_WORLDEDIT_REQUIRED);
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), true);
        if (ref == null) {
            return 0;
        }
        boolean force = opts.force;
        if (force && !Permissions.has(source, "realty.command.schematic.capture.force")) {
            sup.fail(source, MessageKeys.SCHEMATIC_FORCE_NO_PERMISSION);
            return 0;
        }
        int floor = Math.max(ref.bounds().minY(), Math.min(ref.bounds().maxY(), player.blockPosition().getY() - 1));
        Settings settings = realty.config().settings();
        long width = (long) ref.bounds().maxX() - ref.bounds().minX() + 1;
        long height = (long) ref.bounds().maxY() - floor + 1;
        long length = (long) ref.bounds().maxZ() - ref.bounds().minZ() + 1;
        long volume = width * height * length;
        if (settings.schematicMaxVolume() > 0 && volume > settings.schematicMaxVolume()) {
            sup.fail(source, MessageKeys.SCHEMATIC_TOO_LARGE,
                    Placeholder.unparsed("region", ref.id()),
                    Placeholder.unparsed("volume", String.valueOf(volume)),
                    Placeholder.unparsed("cap", String.valueOf(settings.schematicMaxVolume())));
            return 0;
        }
        if (!force) {
            Duration remaining = realty.captureCooldown().remaining(ref.id(), ref.worldId(),
                    Duration.ofSeconds(settings.schematicCaptureCooldownSeconds()));
            if (remaining != null) {
                sup.fail(source, MessageKeys.SCHEMATIC_COOLDOWN,
                        Placeholder.unparsed("region", ref.id()),
                        Placeholder.unparsed("remaining", io.github.md5sha256.realty.api.DurationFormatter.format(remaining)));
                return 0;
            }
        }
        // Membership gate: region members, owners, or the capture.others permission.
        boolean allowed = Permissions.has(source, "realty.command.schematic.capture.others")
                || WorldGuardBridge.hasPlayer(ref.level(), ref.id(), player.getUUID())
                || WorldGuardBridge.isOwnerOrInherited(ref.level(), ref.id(), player.getUUID());
        if (!allowed) {
            ActorContext actor = realty.actors().forRegion(player.getUUID(), false, ref);
            LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
            FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
            boolean manages = (lease != null && actor.mayManage(lease.landlord()))
                    || (freehold != null && (freehold.titleHolderParty() != null
                    ? actor.mayManage(freehold.titleHolderParty()) : actor.mayDispose(freehold)));
            if (!manages) {
                sup.fail(source, MessageKeys.SCHEMATIC_NO_PERMISSION, Placeholder.unparsed("region", ref.id()));
                return 0;
            }
        }
        if (!backend.isRegistered(ref.id(), ref.worldId())) {
            sup.fail(source, MessageKeys.SCHEMATIC_NOT_REGISTERED, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        String regionId = ref.id();
        UUID worldId = ref.worldId();
        com.sk89q.worldedit.world.World weWorld = NeoForgeAdapter.adapt(ref.level());
        CuboidRegion weRegion = new CuboidRegion(weWorld,
                BlockVector3.at(ref.bounds().minX(), floor, ref.bounds().minZ()),
                BlockVector3.at(ref.bounds().maxX(), ref.bounds().maxY(), ref.bounds().maxZ()));
        int dataVersion = WorldEdit.getInstance().getPlatformManager()
                .queryCapability(Capability.WORLD_EDITING).getDataVersion();
        TickSlicedCopy copy = TickSlicedCopy.start(weWorld, weRegion,
                settings.schematicCaptureBlocksPerTick(), realty.tickScheduler(),
                clipboard -> persistSchematic(source, backend, regionId, worldId, clipboard, dataVersion),
                reason -> {
                    realty.captureRegistry().finish(regionId, worldId);
                    sup.fail(source, MessageKeys.SCHEMATIC_ABORTED,
                            Placeholder.unparsed("region", regionId), Placeholder.unparsed("reason", reason));
                });
        if (!realty.captureRegistry().begin(regionId, worldId, copy)) {
            copy.cancel();
            sup.fail(source, MessageKeys.SCHEMATIC_ALREADY_RUNNING, Placeholder.unparsed("region", regionId));
            return 0;
        }
        sup.info(source, MessageKeys.SCHEMATIC_STARTED,
                Placeholder.unparsed("region", regionId), Placeholder.unparsed("volume", String.valueOf(volume)));
        return 1;
    }

    /** Encodes and stores a finished capture off the server thread, then releases the in-flight claim. */
    private void persistSchematic(@NotNull CommandSourceStack source, @NotNull RealtyBackend backend,
                                  @NotNull String regionId, @NotNull UUID worldId, @NotNull Clipboard clipboard,
                                  int dataVersion) {
        realty.executors().dbExec().execute(() -> {
            try {
                byte[] bytes = CaptureEncoding.encode(clipboard, Occlusion::hides, dataVersion);
                boolean stored = backend.storeSchematic(regionId, worldId, bytes);
                realty.mainThread().execute(() -> {
                    if (stored) {
                        realty.captureCooldown().record(regionId, worldId);
                        sup.info(source, MessageKeys.SCHEMATIC_CAPTURED,
                                Placeholder.unparsed("region", regionId),
                                Placeholder.unparsed("size", String.valueOf(bytes.length)));
                    } else {
                        sup.fail(source, MessageKeys.SCHEMATIC_NOT_REGISTERED, Placeholder.unparsed("region", regionId));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.SCHEMATIC_FAILED, failure));
            } finally {
                realty.captureRegistry().finish(regionId, worldId);
            }
        });
    }

    // =============================================================================================
    // subregions
    // =============================================================================================

    private LiteralArgumentBuilder<CommandSourceStack> subregionNode() {
        return Commands.literal("subregion")
                .then(Commands.literal("wand").executes(this::subregionWand))
                .then(Commands.literal("clear").executes(this::subregionClear))
                .then(Commands.literal("confirm")
                        .executes(ctx -> subregionConfirm(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> subregionConfirm(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("delete")
                        .then(Commands.literal("cancel")
                                .then(Commands.argument("region", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .executes(ctx -> subregionCancelDelete(ctx, RealtyCommandSupport.s(ctx, "region")))))
                        .then(Commands.argument("region", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> subregionDelete(ctx, RealtyCommandSupport.s(ctx, "region"), false))
                                .then(Commands.literal("--confirm")
                                        .executes(ctx -> subregionDelete(ctx, RealtyCommandSupport.s(ctx, "region"), true)))))
                .then(Commands.literal("redefine")
                        .then(Commands.argument("region", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> subregionRedefine(ctx, RealtyCommandSupport.s(ctx, "region"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> subregionRedefine(ctx, RealtyCommandSupport.s(ctx, "region"),
                                                RealtyCommandSupport.s(ctx, "args"))))));
    }

    private int subregionWand(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.subregion.wand", "get the subregion wand")) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        player.getInventory().add(realty.subregionWand().createWand());
        sup.info(source, MessageKeys.SUBREGION_WAND_GIVEN);
        return 1;
    }

    private int subregionClear(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        if (realty.subregionWand().get(player.getUUID()) == null) {
            sup.info(source, MessageKeys.SUBREGION_NOTHING_TO_CLEAR);
            return 1;
        }
        realty.subregionWand().clear(player.getUUID());
        sup.info(source, MessageKeys.SUBREGION_SELECTION_CLEARED);
        return 1;
    }

    private int subregionConfirm(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.subregion.confirm", "create subregions")) {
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
        SubregionWandService.Selection selection = realty.subregionWand().get(player.getUUID());
        if (selection == null || !selection.isComplete()) {
            sup.fail(source, MessageKeys.SUBREGION_SELECTION_INCOMPLETE);
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs, Set.of("--price", "--duration",
                "--maxrenewals", "--max-renewals", "--floor", "--ceiling", "--tags"));
        if (opts.positional.isEmpty()) {
            sup.fail(source, MessageKeys.USAGE_SUBREGION_CONFIRM);
            return 0;
        }
        String name = opts.positional.get(0);
        Double price = opts.doubleValue("--price");
        String durationArg = opts.value("--duration");
        Integer maxRenewals = opts.intValue("--maxrenewals");
        if (maxRenewals == null) {
            maxRenewals = opts.intValue("--max-renewals");
        }
        for (int index = 1; index < opts.positional.size(); index++) {
            String token = opts.positional.get(index);
            if (price == null) {
                try {
                    price = Double.parseDouble(token);
                    continue;
                } catch (NumberFormatException ignored) {
                    // next
                }
            }
            if (durationArg == null) {
                durationArg = token;
                continue;
            }
            if (maxRenewals == null) {
                try {
                    maxRenewals = Integer.parseInt(token);
                } catch (NumberFormatException ignored) {
                    // ignore
                }
            }
        }
        double finalPrice = price != null ? price : realty.config().defaults().leaseholdPrice();
        long durationSeconds;
        try {
            durationSeconds = durationArg != null ? RealtyCommandSupport.parseDurationSeconds(durationArg)
                    : realty.config().defaults().leaseholdDurationSeconds();
        } catch (IllegalArgumentException failure) {
            sup.fail(source, MessageKeys.SUBREGION_CREATE_ERROR, Placeholder.unparsed("error", failure.getMessage()));
            return 0;
        }
        int finalMaxRenewals = maxRenewals != null ? maxRenewals : realty.config().defaults().maxRenewals();
        if (finalPrice <= 0 || durationSeconds <= 0 || finalMaxRenewals < -1) {
            sup.fail(source, MessageKeys.SUBREGION_CREATE_ERROR,
                    Placeholder.unparsed("error", "Price and duration must be positive; max renewals must be -1 or more."));
            return 0;
        }
        if (!WorldGuardBridge.isValidId(name)) {
            sup.fail(source, MessageKeys.SUBREGION_INVALID_NAME, Placeholder.unparsed("region", name));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        if (selection.level() != level) {
            sup.fail(source, MessageKeys.SUBREGION_CREATE_ERROR,
                    Placeholder.unparsed("error", "Your selection is in a different world."));
            return 0;
        }
        RegionManager manager = WorldGuardBridge.manager(level);
        if (manager == null) {
            sup.fail(source, MessageKeys.COMMON_REGION_MANAGER_UNAVAILABLE);
            return 0;
        }
        if (manager.getRegion(name) != null) {
            sup.fail(source, MessageKeys.SUBREGION_REGION_EXISTS, Placeholder.unparsed("region", name));
            return 0;
        }
        int floor = opts.intValue("--floor") != null ? opts.intValue("--floor") : selection.minPointY();
        int ceiling = opts.intValue("--ceiling") != null ? opts.intValue("--ceiling") : floor + 15;
        floor = Math.max(level.getMinBuildHeight(), floor);
        ceiling = Math.min(level.getMaxBuildHeight() - 1, Math.max(floor, ceiling));
        Region region = selection.toRegion(floor, ceiling);
        long volume = SubregionSelectionValidator.blockVolume(region);
        int minVolume = realty.config().settings().subregionMinVolume();
        if (volume < minVolume) {
            sup.fail(source, MessageKeys.SUBREGION_TOO_SMALL,
                    Placeholder.unparsed("volume", String.valueOf(volume)),
                    Placeholder.unparsed("min-volume", String.valueOf(minVolume)));
            return 0;
        }
        UUID playerId = player.getUUID();
        UUID worldId = RegionOps.worldId(level);
        boolean bypass = Permissions.has(source, "realty.command.subregion.confirm.bypass") || Permissions.isAdmin(source);
        List<ProtectedRegion> candidates = SubregionSelectionValidator.candidateParents(region, manager);
        ProtectedRegion parent = null;
        FreeholdContractEntity parentFreehold = null;
        Party titleHolder = null;
        boolean creatorRunsPlot = false;
        boolean blacklisted = false;
        for (ProtectedRegion candidate : candidates) {
            if (candidate.getId().equals(name)) {
                continue;
            }
            List<String> tags = backend.getTagIdsByRegion(candidate.getId(), worldId);
            boolean tagBlocked = tags.stream().anyMatch(tag -> realty.config().settings().subregionTagBlacklist()
                    .stream().anyMatch(blocked -> blocked.equalsIgnoreCase(tag)));
            if (tagBlocked) {
                blacklisted = true;
                continue;
            }
            FreeholdContractEntity freehold = backend.getFreeholdContract(candidate.getId(), worldId);
            if (freehold == null) {
                continue;
            }
            RegionOps.RegionRef parentRef = new RegionOps.RegionRef(level, worldId, candidate.getId(),
                    WorldGuardBridge.region(level, candidate.getId()));
            ActorContext actor = realty.actors().forRegion(playerId, bypass, parentRef);
            Party holder = freehold.titleHolderParty();
            boolean runs = holder != null ? actor.mayManage(holder) : actor.mayDispose(freehold);
            if (!bypass && !runs) {
                continue;
            }
            if (parent == null || candidate.volume() < parent.volume()) {
                parent = candidate;
                parentFreehold = freehold;
                titleHolder = holder;
                creatorRunsPlot = runs;
            }
        }
        if (parent == null) {
            if (blacklisted) {
                sup.fail(source, MessageKeys.SUBREGION_TAG_BLACKLISTED,
                        Placeholder.unparsed("region", name), Placeholder.unparsed("tag", ""));
            } else {
                sup.fail(source, MessageKeys.SUBREGION_NO_PARENT_CANDIDATES);
            }
            return 0;
        }
        ProtectedRegion sibling = SubregionSelectionValidator.overlappingSibling(region, parent, manager, null);
        if (sibling != null) {
            sup.fail(source, MessageKeys.SUBREGION_OVERLAPS_SIBLING, Placeholder.unparsed("sibling", sibling.getId()));
            return 0;
        }
        Party landlord = titleHolder != null && creatorRunsPlot ? titleHolder : Party.personal(playerId);
        ProtectedRegion child = SubregionSelectionValidator.toProtectedRegion(name, region).orElse(null);
        if (child == null) {
            sup.fail(source, MessageKeys.SUBREGION_CREATE_ERROR,
                    Placeholder.unparsed("error", "Unsupported selection shape."));
            return 0;
        }
        try {
            manager.addRegion(child);
            child.setParent(parent);
            manager.save();
        } catch (Throwable failure) {
            sup.failError(source, MessageKeys.SUBREGION_CREATE_ERROR, failure);
            return 0;
        }
        boolean success;
        try {
            success = backend.createLeasehold(name, worldId, finalPrice, durationSeconds, finalMaxRenewals, landlord);
        } catch (RuntimeException failure) {
            removeRegionQuietly(manager, name);
            sup.failError(source, MessageKeys.SUBREGION_CREATE_ERROR, failure);
            return 0;
        }
        if (!success) {
            removeRegionQuietly(manager, name);
            sup.fail(source, MessageKeys.SUBREGION_CREATE_ERROR,
                    Placeholder.unparsed("error", "Region '" + name + "' is already registered."));
            return 0;
        }
        String tagsRaw = opts.value("--tags");
        if (tagsRaw != null && !tagsRaw.isBlank()) {
            try (SqlSessionWrapper session = realty.database().openSession(true)) {
                for (String tagId : tagsRaw.split(",")) {
                    String trimmed = tagId.trim();
                    ConfigRegionTag tag = realty.config().realtyTags().get(trimmed);
                    if (tag != null && tagAllowed(source, tag)) {
                        session.regionTagMapper().insert(trimmed, name, worldId);
                    }
                }
            } catch (RuntimeException ignored) {
                // tags are best-effort
            }
        }
        realty.subregionWand().clear(playerId);
        realty.profiles().redrawRegion(name, worldId);
        sup.info(source, MessageKeys.SUBREGION_CREATE_SUCCESS,
                Placeholder.unparsed("region", name), Placeholder.unparsed("parent", parent.getId()));
        return 1;
    }

    private void removeRegionQuietly(RegionManager manager, String name) {
        try {
            manager.removeRegion(name);
            manager.save();
        } catch (Throwable ignored) {
            // best effort rollback
        }
    }

    private int subregionDelete(CommandContext<CommandSourceStack> ctx, String regionArg, boolean confirmed) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.subregion.delete", "delete subregions")) {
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
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, true);
        if (ref == null) {
            return 0;
        }
        if (ref.bounds() == null || ref.bounds().parentId() == null) {
            sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_SUBREGION, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        UUID playerId = player.getUUID();
        if (!confirmed) {
            LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
            if (lease == null) {
                sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_SUBREGION, Placeholder.unparsed("region", ref.id()));
                return 0;
            }
            if (lease.tenantId() == null) {
                sup.info(source, MessageKeys.SUBREGION_DELETE_CONFIRM_VACANT,
                        Placeholder.unparsed("region", ref.id()),
                        Placeholder.unparsed("parent", ref.bounds().parentId()));
            } else {
                LocalDateTime ends = lease.terminationEffectiveDate() != null
                        ? lease.terminationEffectiveDate()
                        : LocalDateTime.now().plusSeconds(realty.config().settings().terminationNoticeSeconds());
                sup.info(source, MessageKeys.SUBREGION_DELETE_CONFIRM_RENTED,
                        Placeholder.unparsed("region", ref.id()),
                        Placeholder.unparsed("date", RealtyCommandSupport.fmtTime(ends)));
            }
            sup.info(source, realty.messages().commandLink(MessageKeys.SUBREGION_DELETE_CONFIRM_LINK,
                    "/realty subregion delete " + ref.id() + " --confirm"));
            return 1;
        }
        boolean bypass = Permissions.has(source, "realty.command.subregion.delete.others") || Permissions.isAdmin(source);
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
                if (lease == null) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_SUBREGION,
                            Placeholder.unparsed("region", ref.id())));
                    return;
                }
                if (lease.tenantId() == null) {
                    RealtyBackend.DeleteLeaseholdResult result = backend.deleteVacantLeasehold(ref.id(), ref.worldId(), actor);
                    realty.mainThread().execute(() -> {
                        if (result instanceof RealtyBackend.DeleteLeaseholdResult.Success) {
                            try {
                                WorldGuardBridge.remove(ref.level(), ref.id());
                            } catch (Throwable failure) {
                                realty.logger().log(java.util.logging.Level.WARNING,
                                        "Deleted subregion '" + ref.id() + "' but could not remove it from WorldGuard", failure);
                            }
                            realty.events().fire(new RealtyEvents.RegionDeleted(ref));
                            sup.info(source, MessageKeys.SUBREGION_DELETE_SUCCESS, Placeholder.unparsed("region", ref.id()));
                        } else if (result instanceof RealtyBackend.DeleteLeaseholdResult.NotAuthorized) {
                            sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_AUTHORIZED, Placeholder.unparsed("region", ref.id()));
                        } else if (result instanceof RealtyBackend.DeleteLeaseholdResult.Occupied occupied) {
                            sup.fail(source, MessageKeys.SUBREGION_DELETE_CONFIRM_RENTED,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("date", RealtyCommandSupport.fmtTime(occupied.terminationEffectiveDate())));
                        } else {
                            sup.fail(source, MessageKeys.SUBREGION_DELETE_CHANGED, Placeholder.unparsed("region", ref.id()));
                        }
                    });
                    return;
                }
                if (!bypass && !actor.mayManage(lease.landlord())) {
                    realty.mainThread().execute(() -> sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_AUTHORIZED,
                            Placeholder.unparsed("region", ref.id())));
                    return;
                }
                LocalDateTime now = LocalDateTime.now();
                LocalDateTime effectiveEnd;
                RealtyBackend.TerminateLeaseholdResult termination = null;
                if (lease.terminationEffectiveDate() != null) {
                    effectiveEnd = lease.terminationEffectiveDate();
                } else {
                    effectiveEnd = now.plusSeconds(realty.config().settings().terminationNoticeSeconds());
                    LocalDateTime currentEnd = lease.endDate() != null ? lease.endDate() : now;
                    LocalDateTime newEnd = currentEnd.isAfter(effectiveEnd) ? currentEnd : effectiveEnd;
                    termination = backend.terminateLease(ref.id(), ref.worldId(), newEnd, effectiveEnd, LeaseholdRoles.LANDLORD);
                    if (!(termination instanceof RealtyBackend.TerminateLeaseholdResult.Success)) {
                        RealtyBackend.TerminateLeaseholdResult failed = termination;
                        realty.mainThread().execute(() -> {
                            if (failed instanceof RealtyBackend.TerminateLeaseholdResult.NotOccupied) {
                                sup.fail(source, MessageKeys.TERMINATE_NOT_OCCUPIED, Placeholder.unparsed("region", ref.id()));
                            } else if (failed instanceof RealtyBackend.TerminateLeaseholdResult.AlreadyTerminating) {
                                sup.fail(source, MessageKeys.TERMINATE_ALREADY_TERMINATING, Placeholder.unparsed("region", ref.id()));
                            } else {
                                sup.fail(source, MessageKeys.SUBREGION_DELETE_CHANGED, Placeholder.unparsed("region", ref.id()));
                            }
                        });
                        return;
                    }
                }
                RealtyBackend.MarkDeletionResult marked = backend.markForDeletion(ref.id(), ref.worldId(), actor);
                LocalDateTime finalEffectiveEnd = effectiveEnd;
                RealtyBackend.TerminateLeaseholdResult finalTermination = termination;
                realty.mainThread().execute(() -> {
                    if (marked instanceof RealtyBackend.MarkDeletionResult.Success) {
                        String date = RealtyCommandSupport.fmtTime(finalEffectiveEnd);
                        if (finalTermination != null) {
                            sup.info(source, MessageKeys.SUBREGION_DELETE_SCHEDULED,
                                    Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("date", date));
                            realty.events().fire(new RealtyEvents.LeaseTerminationScheduled(ref, lease.landlord(),
                                    lease.tenantId(), LeaseholdRoles.LANDLORD, finalEffectiveEnd, 0));
                        } else {
                            sup.info(source, MessageKeys.SUBREGION_DELETE_SCHEDULED_EXISTING,
                                    Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("date", date));
                        }
                        if (lease.tenantId() != null) {
                            realty.notifications().notifyParty(Party.personal(lease.tenantId()), ref,
                                    MessageKeys.NOTIFICATION_TERMINATION_SUBREGION_REMOVED,
                                    Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("date", date));
                        }
                    } else if (marked instanceof RealtyBackend.MarkDeletionResult.AlreadyMarked already) {
                        sup.fail(source, MessageKeys.SUBREGION_DELETE_ALREADY_SCHEDULED,
                                Placeholder.unparsed("region", ref.id()),
                                Placeholder.unparsed("date", RealtyCommandSupport.fmtTime(already.effectiveDate())));
                    } else if (marked instanceof RealtyBackend.MarkDeletionResult.NotAuthorized) {
                        sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_AUTHORIZED, Placeholder.unparsed("region", ref.id()));
                    } else if (marked instanceof RealtyBackend.MarkDeletionResult.NotTerminating) {
                        sup.fail(source, MessageKeys.TERMINATE_CANCEL_NOT_TERMINATING, Placeholder.unparsed("region", ref.id()));
                    } else {
                        sup.fail(source, MessageKeys.SUBREGION_DELETE_CHANGED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.SUBREGION_DELETE_ERROR, failure));
            }
        });
        return 1;
    }

    private int subregionCancelDelete(CommandContext<CommandSourceStack> ctx, String regionArg) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.subregion.delete", "cancel subregion deletes")) {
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
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, true);
        if (ref == null) {
            return 0;
        }
        if (ref.bounds() == null || ref.bounds().parentId() == null) {
            sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_SUBREGION, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        UUID playerId = player.getUUID();
        boolean bypass = Permissions.has(source, "realty.command.subregion.delete.others") || Permissions.isAdmin(source);
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                RealtyBackend.UnmarkDeletionResult result = backend.unmarkForDeletion(ref.id(), ref.worldId(), actor);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.UnmarkDeletionResult.Success ignored -> {
                            sup.info(source, MessageKeys.SUBREGION_DELETE_CANCELLED, Placeholder.unparsed("region", ref.id()));
                            sup.info(source, realty.messages().commandLink(MessageKeys.SUBREGION_DELETE_CANCEL_TERMINATION_LINK,
                                    "/realty terminate cancel " + ref.id()));
                        }
                        case RealtyBackend.UnmarkDeletionResult.NotMarked ignored ->
                                sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_SCHEDULED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.UnmarkDeletionResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_AUTHORIZED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.UnmarkDeletionResult.NoLeaseholdContract ignored ->
                                sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_SUBREGION, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.UnmarkDeletionResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.SUBREGION_DELETE_CHANGED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.SUBREGION_DELETE_ERROR, failure));
            }
        });
        return 1;
    }

    private int subregionRedefine(CommandContext<CommandSourceStack> ctx, String regionArg, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.subregion.redefine", "redefine subregions")) {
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
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, true);
        if (ref == null) {
            return 0;
        }
        if (ref.bounds() == null || ref.bounds().parentId() == null) {
            sup.fail(source, MessageKeys.SUBREGION_DELETE_NOT_SUBREGION, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        SubregionWandService.Selection selection = realty.subregionWand().get(player.getUUID());
        if (selection == null || !selection.isComplete()) {
            sup.fail(source, MessageKeys.SUBREGION_SELECTION_INCOMPLETE);
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        int floor = opts.intValue("--floor") != null ? opts.intValue("--floor") : ref.bounds().minY();
        int ceiling = opts.intValue("--ceiling") != null ? opts.intValue("--ceiling") : ref.bounds().maxY();
        Region region = selection.toRegion(floor, ceiling);
        ServerLevel level = player.serverLevel();
        RegionManager manager = WorldGuardBridge.manager(level);
        if (manager == null) {
            sup.fail(source, MessageKeys.COMMON_REGION_MANAGER_UNAVAILABLE);
            return 0;
        }
        ProtectedRegion parent = manager.getRegion(ref.bounds().parentId());
        if (parent == null) {
            sup.fail(source, MessageKeys.SUBREGION_NO_FREEHOLD, Placeholder.unparsed("region", ref.bounds().parentId()));
            return 0;
        }
        long volume = SubregionSelectionValidator.blockVolume(region);
        int minVolume = realty.config().settings().subregionMinVolume();
        if (volume < minVolume) {
            sup.fail(source, MessageKeys.REDEFINE_TOO_SMALL,
                    Placeholder.unparsed("volume", String.valueOf(volume)),
                    Placeholder.unparsed("min-volume", String.valueOf(minVolume)));
            return 0;
        }
        if (!SubregionSelectionValidator.regionIsFullyContainedByParent(region, parent)) {
            sup.fail(source, MessageKeys.REDEFINE_OUTSIDE_PARENT,
                    Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("parent", parent.getId()));
            return 0;
        }
        ProtectedRegion sibling = SubregionSelectionValidator.overlappingSibling(region, parent, manager, ref.id());
        if (sibling != null) {
            sup.fail(source, MessageKeys.REDEFINE_OVERLAPS_SIBLING,
                    Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("sibling", sibling.getId()));
            return 0;
        }
        ProtectedRegion replacement = SubregionSelectionValidator.toProtectedRegion(ref.id(), region).orElse(null);
        if (replacement == null) {
            sup.fail(source, MessageKeys.REDEFINE_UNSUPPORTED_SELECTION);
            return 0;
        }
        ProtectedRegion oldRegion = manager.getRegion(ref.id());
        if (oldRegion != null) {
            ProtectedRegion childOutside = SubregionSelectionValidator.firstChildOutside(oldRegion, replacement, manager)
                    .orElse(null);
            if (childOutside != null) {
                sup.fail(source, MessageKeys.REDEFINE_CHILD_OUTSIDE,
                        Placeholder.unparsed("region", ref.id()),
                        Placeholder.unparsed("child", childOutside.getId()));
                return 0;
            }
        }
        if (realty.isCaptureInFlight(ref.id(), ref.worldId())) {
            sup.fail(source, MessageKeys.REDEFINE_CAPTURE_RUNNING, Placeholder.unparsed("region", ref.id()));
            return 0;
        }
        UUID playerId = player.getUUID();
        boolean bypass = Permissions.has(source, "realty.command.subregion.redefine.others") || Permissions.isAdmin(source);
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
                UUID occupantId = lease == null ? null : lease.tenantId();
                if (!bypass) {
                    if (lease == null || !actor.mayManage(lease.landlord())) {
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
                realty.mainThread().execute(() -> {
                    long oldVolume = (long) (ref.bounds().maxX() - ref.bounds().minX() + 1) * (ref.bounds().maxY() - ref.bounds().minY() + 1) * (ref.bounds().maxZ() - ref.bounds().minZ() + 1);
                    WorldGuardBridge.RenameResult wg = WorldGuardBridge.redefine(level, ref.id(), replacement);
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
                                Placeholder.unparsed("region", ref.id()), Placeholder.unparsed("error", wg.saveError()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.REDEFINE_ERROR, failure));
            }
        });
        return 1;
    }
}
