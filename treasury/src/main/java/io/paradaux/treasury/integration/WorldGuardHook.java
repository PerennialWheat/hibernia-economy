package io.paradaux.treasury.integration;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.config.WorldConfiguration;
import com.sk89q.worldguard.internal.permission.RegionPermissionModel;
import com.sk89q.worldguard.internal.platform.WorldGuardPlatform;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.flags.registry.FlagConflictException;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.tac5studios.elementsvault.event.ShopAccessEvent;
import com.tac5studios.elementsvault.event.ShopCreateEvent;
import com.tac5studios.elementsvault.shop.ShopPosition;
import de.kuro.worldguard.api.WorldGuardFlagRegistrationEvent;
import de.kuro.worldguard.api.WorldGuardNeoForge;
import de.kuro.worldguard.platform.NeoForgeWorldGuardPlatform;
import de.kuro.worldguard.platform.RegionPermissionResolver;
import io.paradaux.treasury.elements.ElementsIds;
import io.paradaux.treasury.elements.ShopMessages;
import io.paradaux.treasury.internal.model.config.ElementsConfiguration;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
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

    /** Group/permission resolver used for WorldGuard bypass nodes and region owner groups. */
    private static volatile GroupResolver permissionGroups;

    private WorldGuardHook() {}

    public static boolean loaded() {
        return ModList.get().isLoaded("worldguard");
    }

    /**
     * Register the custom {@code allow-shop} flag before WorldGuard locks its registry.
     * WorldGuard NeoForge posts {@link WorldGuardFlagRegistrationEvent} during setup; registering
     * there keeps the flag available when region data loads.
     */
    public static void registerFlag() {
        if (!loaded()) return;
        try {
            Api.registerFlagListener();
        } catch (Throwable ex) {
            log.warn("Could not register the WorldGuard allow-shop flag listener: {}", ex.toString());
        }
    }

    /** Remember the permission backend used for WorldGuard bypass nodes and region owner groups. */
    public static void setPermissionGroups(GroupResolver groups) {
        permissionGroups = groups;
    }

    /** Install the LuckPerms-backed region permission resolver once WorldGuard is ready. */
    public static void onServerStarted(GroupResolver groups) {
        permissionGroups = groups;
        if (!loaded()) return;
        try {
            Api.installResolver();
        } catch (Throwable ex) {
            log.warn("WorldGuard permission resolver setup failed: {}", ex.toString());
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
        private static volatile boolean resolverInstalled;

        static void registerFlagListener() {
            NeoForge.EVENT_BUS.addListener(Api::onFlagRegistration);
            NeoForge.EVENT_BUS.addListener(Api::onProtectionDecision);
        }

        /**
         * Let Elements' own ShopAccessEvent decide and message shop-block interactions. The
         * WorldGuard port's automatic chest/block protection would otherwise cancel the click with
         * its generic message before Elements fires its access hook.
         */
        static void onProtectionDecision(de.kuro.worldguard.api.ProtectionDecisionEvent event) {
            if (event.getLevel() == null || event.getActor() == null || event.getPos() == null) return;
            var action = event.getAction();
            if (action != de.kuro.worldguard.api.ProtectionDecisionEvent.Action.INVENTORY
                    && action != de.kuro.worldguard.api.ProtectionDecisionEvent.Action.USE
                    && action != de.kuro.worldguard.api.ProtectionDecisionEvent.Action.BREAK
                    && action != de.kuro.worldguard.api.ProtectionDecisionEvent.Action.ITEM_ON_BLOCK) {
                return;
            }
            try {
                var eco = com.tac5studios.elementsvault.EconomyAPI.get();
                if (eco.isEmpty()) return;
                var registry = eco.get().shopRegistry();
                if (registry.isEmpty()) return;
                if (registry.get().at(event.getLevel().dimension(), event.getPos()).isPresent()) {
                    event.setAllowed(true);
                }
            } catch (Throwable ignored) {
                // Elements API unavailable; keep WorldGuard's own decision
            }
        }

        static void onFlagRegistration(WorldGuardFlagRegistrationEvent event) {
            try {
                StateFlag flag = new StateFlag("allow-shop", false);
                try {
                    event.getRegistry().register(flag);
                } catch (FlagConflictException | IllegalStateException ex) {
                    flag = (StateFlag) event.getRegistry().get("allow-shop");
                }
                if (flag != null) allowShop = flag;
            } catch (Throwable ex) {
                log.warn("Could not register the WorldGuard allow-shop flag: {}", ex.toString());
            }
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

        /**
         * Replace the port's default resolver with one backed by Treasury's group/permission
         * resolver (LuckPerms when installed) so WorldGuard's bypass nodes and group-based region
         * owners/members work as they do on Paper. Without LuckPerms the port's default resolver
         * stays in place.
         */
        static void installResolver() {
            if (resolverInstalled) return;
            GroupResolver groups = permissionGroups;
            if (groups == null || !groups.isAvailable()) return;
            if (!WorldGuardNeoForge.isReady()) return;
            synchronized (Api.class) {
                if (resolverInstalled) return;
                WorldGuardPlatform raw = WorldGuard.getInstance().getPlatform();
                if (!(raw instanceof NeoForgeWorldGuardPlatform platform)) return;
                platform.setPermissionResolver(new RegionPermissionResolver() {
                    @Override
                    public boolean hasPermission(ServerPlayer player, String permission) {
                        if (player == null || permission == null || permission.isBlank()) return false;
                        try {
                            WorldConfiguration wcfg =
                                    platform.getGlobalStateManager().get(platform.adaptWorld(player.serverLevel()));
                            if (wcfg != null
                                    && wcfg.opPermissions
                                    && player.server.getPlayerList().isOp(player.getGameProfile())) {
                                return true;
                            }
                        } catch (RuntimeException ignored) {
                            // fall through to the permission node check
                        }
                        if (permission.startsWith("worldguard.region.bypass.")) {
                            String suffix = permission.substring("worldguard.region.bypass.".length());
                            if (!suffix.equals("*")) {
                                var dimension = player.serverLevel().dimension();
                                String dimKey = dimension.location().toString();
                                String worldName = ElementsIds.worldName(dimension);
                                String alternate = suffix.equals(dimKey) ? worldName
                                        : suffix.equals(worldName) ? dimKey : null;
                                if (alternate != null && !alternate.equals(suffix)
                                        && groups.hasPermission(player.getUUID(),
                                                "worldguard.region.bypass." + alternate)) {
                                    return true;
                                }
                            }
                        }
                        return groups.hasPermission(player.getUUID(), permission);
                    }

                    @Override
                    public String[] getGroups(ServerPlayer player) {
                        if (player == null) return new String[0];
                        return groups.getGroups(player.getUUID()).toArray(String[]::new);
                    }
                });
                resolverInstalled = true;
                log.info("WorldGuard region permission resolver installed (group/permission backend active).");
            }
        }

        static void ensureResolver() {
            if (!resolverInstalled) installResolver();
        }

        static void onShopCreate(ShopCreateEvent event, ElementsConfiguration config) {
            ensureResolver();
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
                    event.cancel(ShopMessages.denial("You can't create shop here!"));
                }
                return;
            }
            RegionManager manager = manager(level);
            if (manager == null) {
                if (config.isWorldguardUseFlag() || config.isWorldguardOnlyInRegion()) {
                    event.cancel(ShopMessages.denial("You can't create shop here!"));
                }
                return;
            }
            LocalPlayer local = WorldGuardNeoForge.player(player);
            for (BlockPos pos : event.positions()) {
                ApplicableRegionSet regions =
                        manager.getApplicableRegions(BlockVector3.at(pos.getX(), pos.getY(), pos.getZ()));
                boolean allowed;
                if (config.isWorldguardUseFlag()) {
                    allowed = regions.queryState(local, flag()) == StateFlag.State.ALLOW;
                } else if (config.isWorldguardOnlyInRegion()) {
                    allowed = regions.size() > 0;
                } else {
                    allowed = regions.queryState(local, flag()) != StateFlag.State.DENY;
                }
                if (!allowed) {
                    event.cancel(ShopMessages.denial("You can't create shop here!"));
                    return;
                }
            }
        }

        static void onShopAccess(ShopAccessEvent event) {
            ensureResolver();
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
                BlockPos pos = position.pos();
                ApplicableRegionSet regions = manager.getApplicableRegions(BlockVector3.at(pos.getX(), pos.getY(), pos.getZ()));
                if (new RegionPermissionModel(local).mayIgnoreRegionProtection(world)) continue;
                StateFlag flag = level.getBlockEntity(pos) instanceof net.minecraft.world.Container
                        ? Flags.CHEST_ACCESS
                        : Flags.USE;
                if (regions.testState(local, Flags.BUILD) || regions.testState(local, flag)) continue;
                boolean trade = event.action() == ShopAccessEvent.Action.OPEN
                        || event.action() == ShopAccessEvent.Action.TRADE;
                event.cancel(ShopMessages.denial(trade
                        ? "You don't have permission to trade with that shop!"
                        : "You don't have permission to access that shop's storage container!"));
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
