package io.github.md5sha256.realty.neoforge;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import io.github.md5sha256.realty.command.util.BlockPosition;
import io.github.md5sha256.realty.command.util.ExpandingCubeBlockIterator;
import io.github.md5sha256.realty.database.entity.RealtySignEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * NeoForge port of Paper's {@code SafeLocationFinder} + {@code TeleportCommand} search order:
 * WorldGuard {@code tele-loc} flag, then a safe spot near a Realty sign inside the region, then an
 * expanding-cube search inside the region bounds. Unlike the earlier simplistic port, an unsafe
 * region never teleports the player to an arbitrary point.
 */
public final class SafeTeleportFinder {

    private static final Logger LOG = Logger.getLogger("Realty");
    private static final int SIGN_SEARCH_RADIUS = 3;
    private static final int REGION_MAX_TRIES = 50_000;
    private static final Set<net.minecraft.world.level.block.Block> UNSAFE_GROUND = Set.of(
            Blocks.CACTUS, Blocks.MAGMA_BLOCK, Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE,
            Blocks.POINTED_DRIPSTONE, Blocks.SWEET_BERRY_BUSH, Blocks.WITHER_ROSE);
    private static final Set<net.minecraft.world.level.block.Block> UNSAFE_SURROUNDING = Set.of(
            Blocks.LAVA, Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.MAGMA_BLOCK);

    public record Target(double x, double y, double z, float yaw, float pitch) {
    }

    private SafeTeleportFinder() {
    }

    public static @Nullable Target find(@NotNull ServerLevel level, @NotNull RegionOps.RegionRef ref,
                                        @NotNull List<RealtySignEntity> signs, int teleportStartHeight,
                                        float currentYaw, float currentPitch) {
        WorldGuardBridge.RegionBounds bounds = ref.bounds();
        if (bounds == null) {
            return null;
        }
        ProtectedRegion wgRegion = WorldGuardBridge.regionOrNull(level, ref.id());
        if (wgRegion != null) {
            com.sk89q.worldedit.util.Location flagLoc = wgRegion.getFlag(Flags.TELE_LOC);
            if (flagLoc != null) {
                int x = flagLoc.getBlockX();
                int y = flagLoc.getBlockY();
                int z = flagLoc.getBlockZ();
                if (isSafe(level, x, y, z)) {
                    return new Target(x + 0.5, y, z + 0.5, currentYaw, currentPitch);
                }
                LOG.warning("WG flag tele-loc for region '" + ref.id() + "' is unsafe; searching elsewhere");
            }
        }

        for (RealtySignEntity sign : signs) {
            if (!sign.worldId().equals(ref.worldId())) {
                continue;
            }
            if (!contains(bounds, sign.blockX(), sign.blockY(), sign.blockZ())) {
                continue;
            }
            Target nearSign = findNearSign(level, sign.blockX(), sign.blockY(), sign.blockZ());
            if (nearSign != null) {
                return nearSign;
            }
        }

        return findInRegion(level, bounds, teleportStartHeight, currentYaw, currentPitch);
    }

    private static @Nullable Target findNearSign(@NotNull ServerLevel level, int signX, int signY, int signZ) {
        BlockPos signPos = new BlockPos(signX, signY, signZ);
        BlockState signState = level.getBlockState(signPos);
        if (signState.getBlock() instanceof WallSignBlock) {
            Direction facing = signState.getValue(WallSignBlock.FACING);
            int frontX = signX + facing.getStepX();
            int frontZ = signZ + facing.getStepZ();
            for (int yOffset = 0; yOffset >= -1; yOffset--) {
                int candidateY = signY + yOffset;
                if (isSafe(level, frontX, candidateY, frontZ)) {
                    return facingSign(frontX, candidateY, frontZ, signX, signY, signZ);
                }
            }
        }
        ExpandingCubeBlockIterator iterator = new ExpandingCubeBlockIterator(
                signX, signY, signZ, 7 * 7 * 7, level.getMinBuildHeight(), level.getMaxBuildHeight(),
                pos -> true);
        while (iterator.hasNext()) {
            BlockPosition pos = iterator.next();
            if (isSafe(level, pos.x(), pos.y(), pos.z())) {
                return facingSign(pos.x(), pos.y(), pos.z(), signX, signY, signZ);
            }
        }
        return null;
    }

    private static @Nullable Target findInRegion(@NotNull ServerLevel level,
                                                 @NotNull WorldGuardBridge.RegionBounds bounds,
                                                 int teleportStartHeight, float yaw, float pitch) {
        int startX = (bounds.minX() + bounds.maxX()) / 2;
        int startZ = (bounds.minZ() + bounds.maxZ()) / 2;
        int startY;
        if (bounds.maxY() - bounds.minY() >= 100
                && teleportStartHeight <= bounds.maxY() && teleportStartHeight >= bounds.minY()) {
            startY = teleportStartHeight;
        } else {
            startY = (bounds.minY() + bounds.maxY()) / 2;
        }
        if (isSafe(level, startX, startY, startZ)) {
            return new Target(startX + 0.5, startY, startZ + 0.5, yaw, pitch);
        }
        ExpandingCubeBlockIterator iterator = new ExpandingCubeBlockIterator(
                startX, startY, startZ, REGION_MAX_TRIES - 1,
                level.getMinBuildHeight(), level.getMaxBuildHeight(), pos -> true);
        while (iterator.hasNext()) {
            BlockPosition pos = iterator.next();
            if (pos.x() < bounds.minX() || pos.x() > bounds.maxX()
                    || pos.y() < bounds.minY() || pos.y() > bounds.maxY()
                    || pos.z() < bounds.minZ() || pos.z() > bounds.maxZ()) {
                continue;
            }
            if (isSafe(level, pos.x(), pos.y(), pos.z())) {
                return new Target(pos.x() + 0.5, pos.y(), pos.z() + 0.5, yaw, pitch);
            }
        }
        return null;
    }

    private static boolean contains(@NotNull WorldGuardBridge.RegionBounds bounds, int x, int y, int z) {
        return x >= bounds.minX() && x <= bounds.maxX()
                && y >= bounds.minY() && y <= bounds.maxY()
                && z >= bounds.minZ() && z <= bounds.maxZ();
    }

    private static @NotNull Target facingSign(int x, int y, int z, int signX, int signY, int signZ) {
        double dx = (signX + 0.5) - (x + 0.5);
        double dz = (signZ + 0.5) - (z + 0.5);
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        return new Target(x + 0.5, y, z + 0.5, yaw, 0f);
    }

    /** Default safety check: solid non-hazardous ground, passable feet/head, no nearby hazards. */
    public static boolean isSafe(@NotNull ServerLevel level, int x, int y, int z) {
        if (y - 1 < level.getMinBuildHeight() || y + 2 >= level.getMaxBuildHeight()) {
            return false;
        }
        BlockPos pos = new BlockPos(x, y, z);
        BlockPos groundPos = pos.below();
        BlockState ground = level.getBlockState(groundPos);
        if (ground.isAir() || !ground.getFluidState().isEmpty() || !ground.blocksMotion()
                || ground.getCollisionShape(level, groundPos).isEmpty()
                || UNSAFE_GROUND.contains(ground.getBlock())) {
            return false;
        }
        BlockState feet = level.getBlockState(pos);
        BlockState head = level.getBlockState(pos.above());
        BlockState aboveHead = level.getBlockState(pos.above(2));
        if (!passable(level, pos, feet) || !passable(level, pos.above(), head)) {
            return false;
        }
        if (!aboveHead.getFluidState().isEmpty()) {
            return false;
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                for (int dy = -1; dy <= 2; dy++) {
                    BlockState around = level.getBlockState(pos.offset(dx, dy, dz));
                    if (UNSAFE_SURROUNDING.contains(around.getBlock())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean passable(@NotNull ServerLevel level, @NotNull BlockPos pos, @NotNull BlockState state) {
        return state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty();
    }
}
