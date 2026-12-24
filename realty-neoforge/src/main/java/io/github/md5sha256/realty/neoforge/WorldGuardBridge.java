package io.github.md5sha256.realty.neoforge;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import de.kuro.worldguard.api.WorldGuardNeoForge;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * All direct WorldGuard API use lives here. Callers must check {@code ModList.get().isLoaded("worldguard")}
 * (see {@link RegionOps#worldGuardAvailable()}) before touching this class, so the mod still starts
 * cleanly when WorldGuard is absent.
 */
public final class WorldGuardBridge {

    public record RegionBounds(String id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                               int priority, @Nullable String parentId, Set<UUID> owners, Set<UUID> members) {
    }

    private WorldGuardBridge() {
    }

    public static @Nullable RegionManager manager(ServerLevel level) {
        World world = WorldGuardNeoForge.world(level);
        if (world == null) {
            return null;
        }
        return WorldGuard.getInstance().getPlatform().getRegionContainer().get(world);
    }

    public static boolean isValidId(String id) {
        return ProtectedRegion.isValidId(id);
    }

    public static @Nullable RegionBounds region(ServerLevel level, String id) {
        RegionManager manager = manager(level);
        if (manager == null) {
            return null;
        }
        ProtectedRegion region = manager.getRegion(id);
        return region == null ? null : bounds(region);
    }

    public static @Nullable RegionBounds regionAt(ServerLevel level, int x, int y, int z) {
        RegionManager manager = manager(level);
        if (manager == null) {
            return null;
        }
        ApplicableRegionSet set = manager.getApplicableRegions(BlockVector3.at(x, y, z));
        ProtectedRegion best = null;
        for (ProtectedRegion candidate : set) {
            if (best == null || candidate.getPriority() > best.getPriority()) {
                best = candidate;
            }
        }
        return best == null ? null : bounds(best);
    }

    public static boolean createCuboid(ServerLevel level, String id, int minX, int minY, int minZ,
                                       int maxX, int maxY, int maxZ) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) {
            return false;
        }
        if (manager.getRegion(id) != null) {
            return false;
        }
        int ax = Math.min(minX, maxX);
        int ay = Math.min(minY, maxY);
        int az = Math.min(minZ, maxZ);
        int bx = Math.max(minX, maxX);
        int by = Math.max(minY, maxY);
        int bz = Math.max(minZ, maxZ);
        ProtectedCuboidRegion region = new ProtectedCuboidRegion(id,
                BlockVector3.at(ax, ay, az), BlockVector3.at(bx, by, bz));
        manager.addRegion(region);
        manager.save();
        return true;
    }

    public static boolean remove(ServerLevel level, String id) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) {
            return false;
        }
        Set<ProtectedRegion> removed = manager.removeRegion(id);
        if (removed == null || removed.isEmpty()) {
            return false;
        }
        manager.save();
        return true;
    }

    /**
     * Makes {@code owner} the region's only owner and clears its members; a null owner leaves the
     * region with no owners or members.
     */
    public static boolean setOwner(ServerLevel level, String id, @Nullable UUID owner) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) {
            return false;
        }
        ProtectedRegion region = manager.getRegion(id);
        if (region == null) {
            return false;
        }
        region.getOwners().clear();
        if (owner != null) {
            region.getOwners().addPlayer(owner);
        } else {
            // A vacant/unrented region no longer has a tenant or agent members.
            region.getMembers().clear();
        }
        manager.save();
        return true;
    }

    /** Adds/removes a player or group from a region's WorldGuard members list. */
    public static boolean addMember(ServerLevel level, String id, UUID player) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) return false;
        ProtectedRegion region = manager.getRegion(id);
        if (region == null) return false;
        region.getMembers().addPlayer(player);
        manager.save();
        return true;
    }

    public static boolean removeMember(ServerLevel level, String id, UUID player) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) return false;
        ProtectedRegion region = manager.getRegion(id);
        if (region == null) return false;
        region.getMembers().removePlayer(player);
        manager.save();
        return true;
    }

    public static boolean addGroup(ServerLevel level, String id, String group) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) return false;
        ProtectedRegion region = manager.getRegion(id);
        if (region == null) return false;
        region.getMembers().addGroup(group);
        manager.save();
        return true;
    }

    public static boolean removeGroup(ServerLevel level, String id, String group) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) return false;
        ProtectedRegion region = manager.getRegion(id);
        if (region == null) return false;
        region.getMembers().removeGroup(group);
        manager.save();
        return true;
    }

    public static List<String> childRegionIds(ServerLevel level, String parentId) {
        List<String> children = new ArrayList<>();
        RegionManager manager = manager(level);
        if (manager == null) {
            return children;
        }
        ProtectedRegion parent = manager.getRegion(parentId);
        if (parent == null) {
            return children;
        }
        for (ProtectedRegion region : manager.getRegions().values()) {
            ProtectedRegion candidateParent = region.getParent();
            if (candidateParent != null && candidateParent.getId().equals(parent.getId())) {
                children.add(region.getId());
            }
        }
        return children;
    }

    public static Set<String> allRegionIds(ServerLevel level) {
        RegionManager manager = manager(level);
        if (manager == null) {
            return Set.of();
        }
        return new LinkedHashSet<>(manager.getRegions().keySet());
    }

    private static RegionBounds bounds(ProtectedRegion region) {
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();
        ProtectedRegion parent = region.getParent();
        return new RegionBounds(region.getId(),
                min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ(),
                region.getPriority(), parent == null ? null : parent.getId(),
                Set.copyOf(region.getOwners().getUniqueIds()),
                Set.copyOf(region.getMembers().getUniqueIds()));
    }
}
