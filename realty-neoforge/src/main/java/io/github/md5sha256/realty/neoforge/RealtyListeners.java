package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.RegionState;
import io.github.md5sha256.realty.database.SqlSessionWrapper;
import io.github.md5sha256.realty.database.entity.RealtySignEntity;
import io.github.md5sha256.realty.localisation.MessageKeys;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * NeoForge event listeners replacing Paper's listeners: Realty sign interactions/break cleanup,
 * chunk-load sign refresh, and the subregion selection wand.
 */
public final class RealtyListeners {

    private final Realty realty;
    private volatile boolean registered;

    public RealtyListeners(@NotNull Realty realty) {
        this.realty = realty;
    }

    public void attach(@NotNull MinecraftServer server) {
        if (!registered) {
            registered = true;
            NeoForge.EVENT_BUS.register(this);
        }
    }

    public void detach() {
        if (registered) {
            registered = false;
            NeoForge.EVENT_BUS.unregister(this);
        }
    }

    // --- Signs ---

    @SubscribeEvent
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (handleWand(event, true)) {
            return;
        }
        handleSignClick(event, event.getPos(), true);
    }

    @SubscribeEvent
    public void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (handleWand(event, false)) {
            return;
        }
        handleSignClick(event, event.getPos(), false);
    }

    private boolean handleWand(PlayerInteractEvent event, boolean rightClick) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return false;
        }
        if (!realty.subregionWand().isWand(event.getItemStack())) {
            return false;
        }
        if (event instanceof net.neoforged.bus.api.ICancellableEvent cancellable) {
            cancellable.setCanceled(true);
        }
        if (rightClick) {
            var selection = realty.subregionWand().addPoint(player.getUUID(), player.serverLevel(),
                    com.sk89q.worldedit.math.BlockVector3.at(event.getPos().getX(), event.getPos().getY(),
                            event.getPos().getZ()));
            AdventureSupport.actionBar(player, realty.messages().messageFor(
                    selection.isComplete() ? MessageKeys.SUBREGION_HINT_READY : MessageKeys.SUBREGION_HINT_PLACE));
        } else {
            realty.subregionWand().removeLastPoint(player.getUUID());
            var selection = realty.subregionWand().get(player.getUUID());
            AdventureSupport.actionBar(player, realty.messages().messageFor(
                    selection != null && selection.isComplete() ? MessageKeys.SUBREGION_HINT_READY
                            : MessageKeys.SUBREGION_HINT_PLACE));
        }
        return true;
    }

    private void handleSignClick(PlayerInteractEvent event, BlockPos pos, boolean rightClick) {
        ServerPlayer player = event.getEntity() instanceof ServerPlayer p ? p : null;
        if (player == null) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (!(level.getBlockEntity(pos) instanceof SignBlockEntity)) {
            return;
        }
        UUID worldId = RegionOps.worldId(level);
        // Cancellation must be decided synchronously, so the linked-sign lookup runs here (one indexed
        // primary-key read); the profile commands themselves run off the server thread.
        SignService.SignLink sign = realty.signs().signRegionAt(worldId, pos.getX(), pos.getY(), pos.getZ());
        if (sign == null) {
            return;
        }
        if (event instanceof net.neoforged.bus.api.ICancellableEvent cancellable) {
            cancellable.setCanceled(true);
        }
        realty.executors().dbExec().execute(() -> {
            var backend = realty.backend();
            if (backend == null) {
                return;
            }
            RegionState state = backend.getRegionState(sign.regionId(), sign.regionWorldId());
            if (state == null) {
                return;
            }
            Map<String, String> placeholders = backend.getRegionPlaceholders(sign.regionId(), sign.regionWorldId());
            var profile = realty.regionProfiles().resolveSignProfile(sign.regionId(), state, placeholders);
            if (profile == null) {
                return;
            }
            List<String> commands = rightClick ? profile.rightClickCommands() : profile.leftClickCommands();
            if (commands.isEmpty()) {
                return;
            }
            realty.mainThread().execute(() -> {
                for (String command : commands) {
                    try {
                        player.server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), command);
                    } catch (RuntimeException failure) {
                        realty.logger().log(Level.WARNING, "Realty sign command failed: " + command, failure);
                    }
                }
            });
        });
    }

    @SubscribeEvent
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        BlockPos pos = event.getPos();
        if (!(level.getBlockEntity(pos) instanceof SignBlockEntity)) {
            return;
        }
        UUID worldId = RegionOps.worldId(level);
        realty.executors().dbExec().execute(() -> {
            RealtySignEntity sign = realty.signs().signAt(worldId, pos.getX(), pos.getY(), pos.getZ());
            if (sign == null) {
                return;
            }
            try (SqlSessionWrapper session = realty.database().openSession(true)) {
                session.realtySignMapper().deleteByPosition(worldId, pos.getX(), pos.getY(), pos.getZ());
            } catch (RuntimeException failure) {
                realty.logger().log(Level.WARNING, "Could not remove Realty sign row after a sign was broken", failure);
            }
            if (event.getPlayer() instanceof ServerPlayer player) {
                realty.mainThread().execute(() -> AdventureSupport.send(player,
                        realty.messages().messageFor(MessageKeys.SIGN_REMOVE_SUCCESS)));
            }
        });
    }

    @SubscribeEvent
    public void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && realty.ready() && realty.database() != null) {
            realty.executors().dbExec().execute(() -> RegionOps.syncWorld(realty.database(), level));
        }
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel serverLevel && realty.ready()) {
            realty.mainThread().executeLater(() -> realty.signs().chunkLoaded(serverLevel,
                    event.getChunk().getPos().x, event.getChunk().getPos().z));
        }
    }

    @SubscribeEvent
    public void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            // Let the player finish joining, then hand over notices queued while they were away.
            realty.mainThread().executeLater(() -> realty.notifications().deliverPending(player));
        }
    }

    @SubscribeEvent
    public void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            realty.subregionWand().clear(player.getUUID());
        }
    }
}
