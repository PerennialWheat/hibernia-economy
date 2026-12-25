package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.database.Database;
import io.github.md5sha256.realty.database.SqlSessionWrapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Region and world plumbing shared by the commands and the settlement sweep. World ids use the
 * same convention as Business and Treasury's Elements integration:
 * {@code UUID.nameUUIDFromBytes("elements_economy:dimension:" + dimension.location())}.
 */
public final class RegionOps {

    private static final Logger LOG = Logger.getLogger("Realty");

    private RegionOps() {
    }

    public static boolean worldGuardAvailable() {
        return ModList.get().isLoaded("worldguard");
    }

    public static boolean worldEditAvailable() {
        return ModList.get().isLoaded("worldedit");
    }

    public static @NotNull UUID worldId(@NotNull ServerLevel level) {
        String key = "elements_economy:dimension:" + level.dimension().location();
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    /** The loaded level whose Realty world id is {@code worldId}, or null when it is not loaded. */
    public static @Nullable ServerLevel levelForWorldId(@NotNull MinecraftServer server, @NotNull UUID worldId) {
        for (ServerLevel level : server.getAllLevels()) {
            if (worldId(level).equals(worldId)) {
                return level;
            }
        }
        return null;
    }

    /** A region resolved either from WorldGuard (bounds present) or only from the Realty database. */
    public record RegionRef(@NotNull ServerLevel level, @NotNull UUID worldId, @NotNull String id,
                            @Nullable WorldGuardBridge.RegionBounds bounds) {
    }

    public static @Nullable RegionRef regionAt(@NotNull ServerPlayer player) {
        if (!worldGuardAvailable()) {
            return null;
        }
        ServerLevel level = player.serverLevel();
        WorldGuardBridge.RegionBounds bounds = WorldGuardBridge.regionAt(level,
                player.blockPosition().getX(), player.blockPosition().getY(), player.blockPosition().getZ());
        if (bounds == null) {
            return null;
        }
        return new RegionRef(level, worldId(level), bounds.id(), bounds);
    }

    public static @Nullable RegionRef regionInLevel(@NotNull ServerLevel level, @NotNull String id) {
        if (!worldGuardAvailable()) {
            return null;
        }
        WorldGuardBridge.RegionBounds bounds = WorldGuardBridge.region(level, id);
        return bounds == null ? null : new RegionRef(level, worldId(level), id, bounds);
    }

    /**
     * Finds a region by id: first in the preferred level, then in every loaded level through
     * WorldGuard, then in the Realty database (registered regions in any loaded level).
     */
    public static @Nullable RegionRef findRegion(@NotNull MinecraftServer server,
                                                 @Nullable ServerLevel preferred,
                                                 @NotNull String id,
                                                 @NotNull RealtyBackend backend) {
        if (preferred != null) {
            RegionRef local = regionInLevel(preferred, id);
            if (local != null) {
                return local;
            }
        }
        if (worldGuardAvailable()) {
            for (ServerLevel level : server.getAllLevels()) {
                RegionRef found = regionInLevel(level, id);
                if (found != null) {
                    return found;
                }
            }
        }
        List<ServerLevel> levels = new ArrayList<>();
        if (preferred != null) {
            levels.add(preferred);
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (!levels.contains(level)) {
                levels.add(level);
            }
        }
        for (ServerLevel level : levels) {
            UUID worldId = worldId(level);
            try {
                if (backend.isRegistered(id, worldId)) {
                    return new RegionRef(level, worldId, id, null);
                }
            } catch (RuntimeException failure) {
                LOG.log(Level.WARNING, "Could not check whether region '" + id + "' is registered", failure);
            }
        }
        return null;
    }

    /** Makes {@code owner} the region's only WorldGuard owner (and clears members), saving the manager. */
    public static void syncOwner(@NotNull ServerLevel level, @NotNull String id, @Nullable UUID owner) {
        if (!worldGuardAvailable()) {
            return;
        }
        try {
            WorldGuardBridge.setOwner(level, id, owner);
        } catch (Throwable failure) {
            LOG.log(Level.WARNING, "Could not update WorldGuard owners for region '" + id + "'", failure);
        }
    }

    public static void addMember(@NotNull ServerLevel level, @NotNull String id, @NotNull UUID player) {
        if (!worldGuardAvailable()) return;
        try {
            WorldGuardBridge.addMember(level, id, player);
        } catch (Throwable failure) {
            LOG.log(Level.WARNING, "Could not add WorldGuard member to region '" + id + "'", failure);
        }
    }

    public static void removeMember(@NotNull ServerLevel level, @NotNull String id, @NotNull UUID player) {
        if (!worldGuardAvailable()) return;
        try {
            WorldGuardBridge.removeMember(level, id, player);
        } catch (Throwable failure) {
            LOG.log(Level.WARNING, "Could not remove WorldGuard member from region '" + id + "'", failure);
        }
    }

    public static void updateChildLandlords(@NotNull ServerLevel level, @NotNull String parentId,
                                            @NotNull RealtyBackend backend, @NotNull UUID newLandlord) {
        if (!worldGuardAvailable()) {
            return;
        }
        try {
            List<String> children = WorldGuardBridge.childRegionIds(level, parentId);
            if (!children.isEmpty()) {
                backend.updateSubregionLandlords(children, worldId(level), io.github.md5sha256.realty.api.Party.personal(newLandlord));
            }
        } catch (Throwable failure) {
            LOG.log(Level.WARNING, "Could not update subregion landlords for '" + parentId + "'", failure);
        }
    }

    /** Projects one loaded world into RealtyWorld (called on level load). */
    public static void syncWorld(@NotNull Database database, @NotNull ServerLevel level) {
        try (SqlSessionWrapper session = database.openSession(true)) {
            session.realtyWorldMapper().upsert(worldId(level), level.dimension().location().toString());
        } catch (RuntimeException failure) {
            LOG.log(Level.WARNING, "Failed to project world " + level.dimension().location()
                    + " into the RealtyWorld table", failure);
        }
    }

    /** Projects loaded worlds into RealtyWorld, like the Paper WorldRegistrar does. */
    public static void syncWorlds(@NotNull Database database, @NotNull MinecraftServer server) {
        try (SqlSessionWrapper session = database.openSession(true)) {
            for (ServerLevel level : server.getAllLevels()) {
                session.realtyWorldMapper().upsert(worldId(level), level.dimension().location().toString());
            }
        } catch (RuntimeException failure) {
            LOG.log(Level.WARNING, "Failed to project loaded worlds into the RealtyWorld table", failure);
        }
    }
}
