package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.api.RegionState;
import io.github.md5sha256.realty.database.ChunkBounds;
import io.github.md5sha256.realty.database.SqlSessionWrapper;
import io.github.md5sha256.realty.database.entity.RealtySignEntity;
import io.github.md5sha256.realty.database.entity.RealtySignRegionEntity;
import net.kyori.adventure.text.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Realty signs on NeoForge: rows in {@code RealtySign} link a physical sign to a region; the sign's
 * front text is driven by the region's sign profile (profiles.yml) and refreshed when the region's
 * state changes or its chunk loads. Click interactions are handled by {@link RealtyListeners}.
 */
public final class SignService {

    private final Realty realty;

    public SignService(@NotNull Realty realty) {
        this.realty = realty;
    }

    /** Inserts a sign row for a registered region and applies its profile text. Main thread. */
    public boolean placeSign(@NotNull String regionId, @NotNull UUID regionWorldId, @NotNull ServerLevel signLevel,
                             int x, int y, int z) {
        RealtyBackend backend = realty.backend();
        if (backend == null) {
            return false;
        }
        UUID signWorldId = RegionOps.worldId(signLevel);
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            if (session.realtyRegionMapper().selectByWorldGuardRegion(regionId, regionWorldId) == null) {
                return false;
            }
            session.realtySignMapper().insert(signWorldId, x, y, z, regionId, regionWorldId);
        } catch (RuntimeException failure) {
            realty.logger().log(Level.WARNING, "Could not register Realty sign at " + x + "," + y + "," + z, failure);
            return false;
        }
        refreshSign(signLevel, x, y, z, regionId, regionWorldId);
        return true;
    }

    public boolean removeSign(@NotNull UUID signWorldId, int x, int y, int z) {
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            int deleted = session.realtySignMapper().deleteByPosition(signWorldId, x, y, z);
            if (deleted > 0) {
                realty.mainThread().execute(() -> {
                    ServerLevel level = levelFor(signWorldId);
                    if (level != null && level.isLoaded(new BlockPos(x, y, z))) {
                        clearSign(level, new BlockPos(x, y, z));
                    }
                });
                return true;
            }
            return false;
        } catch (RuntimeException failure) {
            realty.logger().log(Level.WARNING, "Could not remove Realty sign at " + x + "," + y + "," + z, failure);
            return false;
        }
    }

    public @NotNull List<RealtySignEntity> listSigns(@NotNull String regionId, @NotNull UUID regionWorldId) {
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            return session.realtySignMapper().selectByRegion(regionId, regionWorldId);
        } catch (RuntimeException failure) {
            realty.logger().log(Level.WARNING, "Could not list Realty signs for " + regionId, failure);
            return List.of();
        }
    }

    /** Looks up the region linked to a sign position, or null when it is not a Realty sign. */
    public @Nullable RealtySignEntity signAt(@NotNull UUID worldId, int x, int y, int z) {
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            return session.realtySignMapper().selectByPosition(worldId, x, y, z);
        } catch (RuntimeException failure) {
            return null;
        }
    }

    public record SignLink(@NotNull String regionId, @NotNull UUID regionWorldId) {
    }

    /** The WorldGuard region id and region world id linked to a sign position, or null when not a sign. */
    public @Nullable SignLink signRegionAt(@NotNull UUID worldId, int x, int y, int z) {
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            RealtySignEntity sign = session.realtySignMapper().selectByPosition(worldId, x, y, z);
            if (sign == null) {
                return null;
            }
            var region = session.realtyRegionMapper().selectById(sign.realtyRegionId());
            return region == null ? null : new SignLink(region.worldGuardRegionId(), region.worldId());
        } catch (RuntimeException failure) {
            return null;
        }
    }

    /** Refreshes every loaded sign of a region after its state, flags or placeholders changed. */
    public void updateRegionSigns(@NotNull String regionId, @NotNull UUID regionWorldId) {
        RealtyBackend backend = realty.backend();
        if (backend == null) {
            return;
        }
        realty.executors().dbExec().execute(() -> {
            List<RealtySignEntity> signs = listSigns(regionId, regionWorldId);
            if (signs.isEmpty()) {
                return;
            }
            RegionState state = backend.getRegionState(regionId, regionWorldId);
            if (state == null) {
                return;
            }
            Map<String, String> placeholders = backend.getRegionPlaceholders(regionId, regionWorldId);
            realty.mainThread().execute(() -> {
                for (RealtySignEntity sign : signs) {
                    ServerLevel level = levelFor(sign.worldId());
                    if (level != null) {
                        applySign(level, sign.blockX(), sign.blockY(), sign.blockZ(), regionId, state, placeholders);
                    }
                }
            });
        });
    }

    /** Applies profile text to one sign, if its chunk is loaded. Must run on the main thread. */
    public void refreshSign(@NotNull ServerLevel signLevel, int x, int y, int z, @NotNull String regionId,
                            @NotNull UUID regionWorldId) {
        RealtyBackend backend = realty.backend();
        if (backend == null) {
            return;
        }
        RegionState state = backend.getRegionState(regionId, regionWorldId);
        if (state == null) {
            return;
        }
        Map<String, String> placeholders = backend.getRegionPlaceholders(regionId, regionWorldId);
        applySign(signLevel, x, y, z, regionId, state, placeholders);
    }

    /** Applies the resolved sign profile to the sign block, if loaded and still a sign. Main thread. */
    public void applySign(@NotNull ServerLevel level, int x, int y, int z, @NotNull String regionId,
                          @NotNull RegionState state, @NotNull Map<String, String> placeholders) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isLoaded(pos)) {
            return;
        }
        RegionProfileService.ResolvedSignProfile profile = realty.regionProfiles()
                .resolveSignProfile(regionId, state, placeholders);
        if (profile == null) {
            return;
        }
        if (!(level.getBlockEntity(pos) instanceof SignBlockEntity sign)) {
            return;
        }
        SignText text = sign.getFrontText();
        boolean changed = false;
        for (int i = 0; i < 4; i++) {
            Component wanted = i < profile.lines().size() ? profile.lines().get(i) : Component.empty();
            net.minecraft.network.chat.Component vanilla = AdventureSupport.toVanilla(wanted);
            if (!text.getMessage(i, false).equals(vanilla)) {
                text = text.setMessage(i, vanilla);
                changed = true;
            }
        }
        if (changed) {
            sign.setText(text, true);
            sign.setChanged();
            level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), 3);
        }
    }

    public void clearSign(@NotNull ServerLevel level, @NotNull BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof SignBlockEntity sign)) {
            return;
        }
        SignText text = sign.getFrontText();
        boolean changed = false;
        for (int i = 0; i < 4; i++) {
            if (!text.getMessage(i, false).getString().isEmpty()) {
                text = text.setMessage(i, net.minecraft.network.chat.Component.empty());
                changed = true;
            }
        }
        if (changed) {
            sign.setText(text, true);
            sign.setChanged();
            level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), 3);
        }
    }

    /** Called when a chunk loads: reads its Realty signs and applies their profiles. Main thread entry. */
    public void chunkLoaded(@NotNull ServerLevel level, int chunkX, int chunkZ) {
        RealtyBackend backend = realty.backend();
        if (backend == null) {
            return;
        }
        UUID worldId = RegionOps.worldId(level);
        realty.executors().dbExec().execute(() -> {
            List<RealtySignRegionEntity> signs;
            try (SqlSessionWrapper session = realty.database().openSession(true)) {
                signs = session.realtySignMapper().selectByChunks(worldId,
                        List.of(ChunkBounds.ofChunk(chunkX, chunkZ)));
            } catch (RuntimeException failure) {
                return;
            }
            if (signs.isEmpty()) {
                return;
            }
            realty.mainThread().execute(() -> {
                for (RealtySignRegionEntity sign : signs) {
                    RegionState state = backend.getRegionState(sign.worldGuardRegionId(), sign.regionWorldId());
                    if (state == null) {
                        continue;
                    }
                    Map<String, String> placeholders = backend.getRegionPlaceholders(sign.worldGuardRegionId(),
                            sign.regionWorldId());
                    applySign(level, sign.blockX(), sign.blockY(), sign.blockZ(),
                            sign.worldGuardRegionId(), state, placeholders);
                }
            });
        });
    }

    private @Nullable ServerLevel levelFor(@NotNull UUID worldId) {
        return realty.currentServer() == null ? null : RegionOps.levelForWorldId(realty.currentServer(), worldId);
    }
}
