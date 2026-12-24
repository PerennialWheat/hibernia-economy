package io.github.md5sha256.realty.neoforge;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.Flag;
import com.sk89q.worldguard.protection.flags.FlagContext;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.InvalidFlagFormat;
import com.sk89q.worldguard.protection.flags.RegionGroup;
import com.sk89q.worldguard.protection.flags.RegionGroupFlag;
import com.sk89q.worldguard.protection.flags.registry.FlagRegistry;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.managers.storage.StorageException;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedPolygonalRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import de.kuro.worldguard.api.WorldGuardNeoForge;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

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
        // A new title/tenant (or a vacant plot) starts without the previous holder's members.
        region.getMembers().clear();
        if (owner != null) {
            region.getOwners().addPlayer(owner);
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

    public record Domain(Set<UUID> players, Set<String> groups) {
    }

    public static @Nullable Domain owners(ServerLevel level, String id) {
        ProtectedRegion region = regionOrNull(level, id);
        if (region == null) {
            return null;
        }
        return new Domain(Set.copyOf(region.getOwners().getUniqueIds()), Set.copyOf(region.getOwners().getGroups()));
    }

    public static @Nullable Domain members(ServerLevel level, String id) {
        ProtectedRegion region = regionOrNull(level, id);
        if (region == null) {
            return null;
        }
        return new Domain(Set.copyOf(region.getMembers().getUniqueIds()), Set.copyOf(region.getMembers().getGroups()));
    }

    public static @Nullable ProtectedRegion regionOrNull(ServerLevel level, String id) {
        RegionManager manager = manager(level);
        return manager == null ? null : manager.getRegion(id);
    }

    /** Replaces the region's owners as a whole (players and permission groups); members are left alone. */
    public static boolean setOwners(ServerLevel level, String id, Set<UUID> players, Set<String> groups) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) {
            return false;
        }
        ProtectedRegion region = manager.getRegion(id);
        if (region == null) {
            return false;
        }
        region.getOwners().clear();
        for (UUID player : players) {
            region.getOwners().addPlayer(player);
        }
        for (String group : groups) {
            region.getOwners().addGroup(group);
        }
        manager.save();
        return true;
    }

    public static boolean setMembers(ServerLevel level, String id, Set<UUID> players, Set<String> groups) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) {
            return false;
        }
        ProtectedRegion region = manager.getRegion(id);
        if (region == null) {
            return false;
        }
        region.getMembers().clear();
        for (UUID player : players) {
            region.getMembers().addPlayer(player);
        }
        for (String group : groups) {
            region.getMembers().addGroup(group);
        }
        manager.save();
        return true;
    }

    public static boolean hasGroup(ServerLevel level, String id, String group) {
        ProtectedRegion region = regionOrNull(level, id);
        return region != null && region.getMembers().getGroups().contains(group.toLowerCase(java.util.Locale.ROOT));
    }

    public static boolean hasPlayer(ServerLevel level, String id, UUID player) {
        ProtectedRegion region = regionOrNull(level, id);
        return region != null && region.getMembers().contains(player);
    }

    /** Whether the player is an owner of the region or of any parent region (WorldGuard's isOwner). */
    public static boolean isOwnerOrInherited(ServerLevel level, String id, UUID player) {
        ProtectedRegion region = regionOrNull(level, id);
        if (region == null) {
            return false;
        }
        if (region.getOwners().contains(player)) {
            return true;
        }
        ProtectedRegion parent = region.getParent();
        while (parent != null) {
            if (parent.getOwners().contains(player)) {
                return true;
            }
            parent = parent.getParent();
        }
        return false;
    }

    public static boolean isDirectOwner(ServerLevel level, String id, UUID player) {
        ProtectedRegion region = regionOrNull(level, id);
        return region != null && region.getOwners().contains(player);
    }

    public static boolean isDirectOwnerGroup(ServerLevel level, String id, Set<String> playerGroups) {
        ProtectedRegion region = regionOrNull(level, id);
        if (region == null) {
            return false;
        }
        for (String group : region.getOwners().getGroups()) {
            if (playerGroups.contains(group.toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** Applies a resolved flag profile to a region: clears existing flags, sets each and the priority. */
    public static boolean applyFlags(ServerLevel level, String id, @Nullable Integer priority,
                                     Map<String, String> flags, Logger logger) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) {
            return false;
        }
        ProtectedRegion region = manager.getRegion(id);
        if (region == null) {
            return false;
        }
        region.setFlags(Map.of());
        FlagRegistry registry = WorldGuard.getInstance().getFlagRegistry();
        for (Map.Entry<String, String> entry : flags.entrySet()) {
            String flagName = entry.getKey();
            Flag<?> flag = registry.get(flagName);
            if (flag == null) {
                logger.warning("Unknown WorldGuard flag: " + flagName);
                continue;
            }
            String rawValue = entry.getValue() == null ? "" : entry.getValue();
            ParsedFlag parsed = parseGroupSuffix(rawValue, logger);
            try {
                setFlag(region, flag, parsed.value());
            } catch (InvalidFlagFormat ex) {
                logger.warning("Invalid value '" + parsed.value() + "' for flag '" + flagName + "': " + ex.getMessage());
                continue;
            }
            if (parsed.group() != null) {
                RegionGroupFlag groupFlag = flag.getRegionGroupFlag();
                if (groupFlag != null) {
                    region.setFlag(groupFlag, parsed.group());
                } else {
                    logger.warning("Flag '" + flagName + "' does not support region groups");
                }
            }
        }
        if (priority != null) {
            region.setPriority(priority);
        }
        manager.save();
        return true;
    }

    private record ParsedFlag(String value, @Nullable RegionGroup group) {
    }

    private static ParsedFlag parseGroupSuffix(String rawValue, Logger logger) {
        int groupIndex = rawValue.indexOf("-g ");
        if (groupIndex == -1) {
            return new ParsedFlag(rawValue.trim(), null);
        }
        String value = rawValue.substring(0, groupIndex).trim();
        String groupName = rawValue.substring(groupIndex + 3).trim();
        try {
            return new ParsedFlag(value, RegionGroup.valueOf(groupName.toUpperCase(java.util.Locale.ROOT)));
        } catch (IllegalArgumentException ex) {
            logger.warning("Unknown region group: " + groupName);
            return new ParsedFlag(value, null);
        }
    }

    private static <T> void setFlag(ProtectedRegion region, Flag<T> flag, String value) throws InvalidFlagFormat {
        FlagContext context = FlagContext.create().setObject("region", region).setInput(value).build();
        T parsed = flag.parseInput(context);
        region.setFlag(flag, parsed);
    }

    public record RenameResult(boolean ok, @Nullable String newId, @Nullable String saveError) {
    }

    /** Replaces the region with a same-shape copy under {@code newId}, reparents children and saves. */
    public static RenameResult rename(ServerLevel level, String oldId, String newId) {
        RegionManager manager = manager(level);
        if (manager == null || manager.hasRegion(newId)) {
            return new RenameResult(false, null, null);
        }
        ProtectedRegion old = manager.getRegion(oldId);
        if (old == null || !(old instanceof ProtectedCuboidRegion || old instanceof ProtectedPolygonalRegion)) {
            return new RenameResult(false, null, null);
        }
        ProtectedRegion copy;
        if (old instanceof ProtectedPolygonalRegion polygon) {
            copy = new ProtectedPolygonalRegion(newId, old.isTransient(), polygon.getPoints(),
                    old.getMinimumPoint().y(), old.getMaximumPoint().y());
        } else {
            copy = new ProtectedCuboidRegion(newId, old.isTransient(), old.getMinimumPoint(), old.getMaximumPoint());
        }
        takePlace(manager, old, copy);
        manager.removeRegion(oldId);
        try {
            manager.save();
            return new RenameResult(true, newId, null);
        } catch (StorageException ex) {
            return new RenameResult(true, newId, String.valueOf(ex.getMessage()));
        }
    }

    /** Replaces the region with a same-id, same-shape-class region, keeping owners, members, flags, priority and parent. */
    public static RenameResult redefine(ServerLevel level, String id, ProtectedRegion replacement) {
        RegionManager manager = manager(level);
        if (manager == null) {
            return new RenameResult(false, null, null);
        }
        ProtectedRegion old = manager.getRegion(id);
        if (old == null) {
            return new RenameResult(false, null, null);
        }
        takePlace(manager, old, replacement);
        try {
            manager.save();
            return new RenameResult(true, id, null);
        } catch (StorageException ex) {
            return new RenameResult(true, id, String.valueOf(ex.getMessage()));
        }
    }

    /** Replaces the region's shape with a cuboid of the same id, keeping owners, members, flags, priority and parent. */
    public static RenameResult redefineCuboid(ServerLevel level, String id, int minX, int minY, int minZ,
                                              int maxX, int maxY, int maxZ) {
        RegionManager manager = manager(level);
        if (manager == null) {
            return new RenameResult(false, null, null);
        }
        ProtectedRegion old = manager.getRegion(id);
        if (old == null) {
            return new RenameResult(false, null, null);
        }
        int ax = Math.min(minX, maxX);
        int ay = Math.min(minY, maxY);
        int az = Math.min(minZ, maxZ);
        int bx = Math.max(minX, maxX);
        int by = Math.max(minY, maxY);
        int bz = Math.max(minZ, maxZ);
        ProtectedRegion replacement = new ProtectedCuboidRegion(id, old.isTransient(),
                BlockVector3.at(ax, ay, az), BlockVector3.at(bx, by, bz));
        takePlace(manager, old, replacement);
        try {
            manager.save();
            return new RenameResult(true, id, null);
        } catch (StorageException ex) {
            return new RenameResult(true, id, String.valueOf(ex.getMessage()));
        }
    }

    private static void takePlace(RegionManager manager, ProtectedRegion old, ProtectedRegion replacement) {
        try {
            replacement.copyFrom(old);
            manager.addRegion(replacement);
            for (ProtectedRegion child : List.copyOf(manager.getRegions().values())) {
                if (old.equals(child.getParent())) {
                    child.setParent(replacement);
                }
            }
        } catch (ProtectedRegion.CircularInheritanceException ex) {
            throw new IllegalStateException("Replacing " + old.getId() + " made a parent cycle", ex);
        }
    }

    public static boolean setParent(ServerLevel level, String childId, @Nullable String parentId) throws Exception {
        RegionManager manager = manager(level);
        if (manager == null) {
            return false;
        }
        ProtectedRegion child = manager.getRegion(childId);
        if (child == null) {
            return false;
        }
        child.setParent(parentId == null ? null : manager.getRegion(parentId));
        manager.save();
        return true;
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
