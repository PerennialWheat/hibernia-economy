package io.paradaux.treasury.integration;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.flags.registry.FlagConflictException;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.tac5studios.elementsvault.event.ShopAccessEvent;
import com.tac5studios.elementsvault.event.ShopCreateEvent;
import com.tac5studios.elementsvault.shop.ShopPosition;
import de.kuro.worldguard.api.WorldGuardNeoForge;
import io.paradaux.treasury.elements.ElementsIds;
import io.paradaux.treasury.internal.model.config.ElementsConfiguration;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;

/**
 * Optional WorldGuard companion for Elements shops. The outer class stays free of WorldGuard
 * types so Treasury still loads when WorldGuard is absent; {@link Api} is only touched after
 * the mod is confirmed present.
 */
public final class WorldGuardHook {

    private static final Logger log = LoggerFactory.getLogger(WorldGuardHook.class);

    private WorldGuardHook() {}

    public static boolean loaded() {
        return ModList.get().isLoaded("worldguard");
    }

    /** Register the custom {@code allow-shop} flag before WorldGuard locks its registry. */
    public static void registerFlag() {
        if (!loaded()) return;
        try {
            Api.registerFlag();
        } catch (Throwable ex) {
            log.warn("Could not register the WorldGuard allow-shop flag: {}", ex.toString());
        }
    }

    public static void onShopCreate(ShopCreateEvent event, ElementsConfiguration config) {
        if (!loaded() || !config.isWorldguardEnabled() || event.isCanceled()) return;
        try {
            Api.onShopCreate(event, config);
        } catch (Throwable ex) {
            log.warn("WorldGuard shop-create check failed: {}", ex.toString());
        }
    }

    public static void onShopAccess(ShopAccessEvent event, ElementsConfiguration config) {
        if (!loaded() || !config.isWorldguardUseProtection() || event.isCanceled()) return;
        try {
            Api.onShopAccess(event);
        } catch (Throwable ex) {
            log.warn("WorldGuard shop-access check failed: {}", ex.toString());
        }
    }

    /** Highest-priority applicable region id at a legacy world name + block position, or "". */
    public static String regionName(String worldName, int x, int y, int z) {
        if (!loaded() || worldName == null || worldName.isBlank()) return "";
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return "";
        for (ServerLevel level : server.getAllLevels()) {
            if (worldName.equals(ElementsIds.worldName(level.dimension()))) {
                try {
                    return Api.regionName(level, x, y, z);
                } catch (Throwable ex) {
                    return "";
                }
            }
        }
        return "";
    }

    /** All WorldGuard-API calls live here. */
    private static final class Api {
        private static volatile StateFlag allowShop;

        static void registerFlag() {
            flag();
        }

        static StateFlag flag() {
            StateFlag existing = allowShop;
            if (existing != null) return existing;
            synchronized (Api.class) {
                if (allowShop != null) return allowShop;
                StateFlag flag;
                try {
                    flag = new StateFlag("allow-shop", false);
                    WorldGuard.getInstance().getFlagRegistry().register(flag);
                } catch (FlagConflictException | IllegalStateException ex) {
                    flag = (StateFlag) WorldGuard.getInstance().getFlagRegistry().get("allow-shop");
                }
                if (flag == null) {
                    flag = new StateFlag("allow-shop", false);
                }
                allowShop = flag;
                return flag;
            }
        }

        static void onShopCreate(ShopCreateEvent event, ElementsConfiguration config) {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            ServerPlayer player = server.getPlayerList().getPlayer(event.player());
            if (player == null) return;
            onShopCreate(event, config, player);
        }

        static void onShopCreate(ShopCreateEvent event, ElementsConfiguration config, ServerPlayer player) {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null || event.positions().isEmpty() || player == null) return;
            ServerLevel level = server.getLevel(event.dimension());
            if (level == null) {
                if (config.isWorldguardUseFlag() || config.isWorldguardOnlyInRegion()) {
                    event.cancel(Component.literal("You can only make shops inside a WorldGuard region."));
                }
                return;
            }
            RegionManager manager = manager(level);
            if (manager == null) {
                if (config.isWorldguardUseFlag() || config.isWorldguardOnlyInRegion()) {
                    event.cancel(Component.literal("You can only make shops inside a WorldGuard region."));
                }
                return;
            }
            BlockPos pos = event.positions().get(0);
            ApplicableRegionSet regions = manager.getApplicableRegions(BlockVector3.at(pos.getX(), pos.getY(), pos.getZ()));
            LocalPlayer local = WorldGuardNeoForge.player(player);
            if (config.isWorldguardUseFlag()) {
                if (regions.queryState(local, flag()) != StateFlag.State.ALLOW) {
                    event.cancel(Component.literal("You can't make a shop here: the region needs allow-shop."));
                }
            } else if (config.isWorldguardOnlyInRegion()) {
                if (regions.getRegions().stream().noneMatch(region -> !region.getId().equals("__global__"))) {
                    event.cancel(Component.literal("You can only make shops inside a WorldGuard region."));
                }
            } else if (regions.queryState(local, flag()) == StateFlag.State.DENY) {
                event.cancel(Component.literal("Shops aren't allowed in this region."));
            }
        }

        static void onShopAccess(ShopAccessEvent event) {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            ServerPlayer player = server.getPlayerList().getPlayer(event.player());
            if (player == null) return;
            onShopAccess(event, player);
        }

        static void onShopAccess(ShopAccessEvent event, ServerPlayer player) {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null || player == null) return;
            for (ShopPosition position : event.shop().positions()) {
                ServerLevel level = server.getLevel(position.dimension());
                if (level == null) continue;
                RegionManager manager = manager(level);
                if (manager == null) continue;
                World world = WorldGuardNeoForge.world(level);
                LocalPlayer local = WorldGuardNeoForge.player(player);
                if (WorldGuard.getInstance().getPlatform().getSessionManager().hasBypass(local, world)) continue;
                BlockPos pos = position.pos();
                ApplicableRegionSet regions = manager.getApplicableRegions(BlockVector3.at(pos.getX(), pos.getY(), pos.getZ()));
                if (regions.size() == 0) continue;
                if (regions.testState(local, Flags.BUILD) || regions.testState(local, Flags.CHEST_ACCESS)) continue;
                event.cancel(Component.literal("You don't have permission to use shops here."));
                return;
            }
        }

        static String regionName(ServerLevel level, int x, int y, int z) {
            if (!WorldGuardNeoForge.isReady()) return "";
            RegionManager manager = manager(level);
            if (manager == null) return "";
            ApplicableRegionSet regions = manager.getApplicableRegions(BlockVector3.at(x, y, z));
            return regions.getRegions().stream()
                    .filter(region -> !region.getId().equals("__global__"))
                    .sorted(Comparator.comparingInt(ProtectedRegion::getPriority).reversed()
                            .thenComparing(ProtectedRegion::getId))
                    .map(ProtectedRegion::getId)
                    .findFirst()
                    .orElse("");
        }

        private static RegionManager manager(ServerLevel level) {
            if (!WorldGuardNeoForge.isReady()) return null;
            World world = WorldGuardNeoForge.world(level);
            return WorldGuard.getInstance().getPlatform().getRegionContainer().get(world);
        }
    }
}
