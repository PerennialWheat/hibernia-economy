package io.github.md5sha256.realty.neoforge;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.query.QueryOptions;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** Optional LuckPerms group-membership lookups (replaces Vault's permission service on Paper). */
public final class LuckPermsBridge {

    private static volatile LuckPerms luckPerms;

    private LuckPermsBridge() {
    }

    public static boolean available() {
        return ModList.get().isLoaded("luckperms") && luckPerms() != null;
    }

    /** Whether the player belongs to the permission group, directly or inherited. */
    public static boolean playerInGroup(@Nullable UUID playerId, String groupName) {
        LuckPerms lp = luckPerms();
        if (lp == null || playerId == null || groupName == null || groupName.isBlank()) {
            return false;
        }
        try {
            User user = lp.getUserManager().getUser(playerId);
            if (user == null) {
                return false;
            }
            QueryOptions options = user.getQueryOptions();
            var contextManager = lp.getContextManager();
            var player = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer() == null ? null
                    : net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().getPlayerList()
                    .getPlayer(playerId);
            if (player != null && contextManager != null) {
                QueryOptions contextual = contextManager.getQueryOptions(player);
                if (contextual != null) {
                    options = contextual;
                }
            }
            return user.getCachedData().getPermissionData(options)
                    .checkPermission("group." + groupName.toLowerCase(java.util.Locale.ROOT)).asBoolean();
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** The highest numeric suffix among the player's effective LuckPerms nodes starting with {@code prefix}. */
    public static int maxNumericNode(@Nullable UUID playerId, String prefix) {
        LuckPerms lp = luckPerms();
        if (lp == null || playerId == null) {
            return 0;
        }
        int max = 0;
        try {
            User user = lp.getUserManager().getUser(playerId);
            if (user == null) {
                return 0;
            }
            QueryOptions options = user.getQueryOptions();
            var contextManager = lp.getContextManager();
            var player = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer() == null ? null
                    : net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().getPlayerList()
                    .getPlayer(playerId);
            if (player != null && contextManager != null) {
                QueryOptions contextual = contextManager.getQueryOptions(player);
                if (contextual != null) {
                    options = contextual;
                }
            }
            var permissions = user.getCachedData().getPermissionData(options).getPermissionMap();
            if (permissions == null) {
                return 0;
            }
            for (var entry : permissions.entrySet()) {
                if (!Boolean.TRUE.equals(entry.getValue()) || !entry.getKey().startsWith(prefix)) {
                    continue;
                }
                String suffix = entry.getKey().substring(prefix.length());
                max = Math.max(max, io.github.md5sha256.realty.util.Digits.parse(suffix).orElse(0));
            }
        } catch (RuntimeException | LinkageError ignored) {
            return max;
        }
        return max;
    }

    private static LuckPerms luckPerms() {
        LuckPerms current = luckPerms;
        if (current != null) {
            return current;
        }
        synchronized (LuckPermsBridge.class) {
            if (luckPerms == null) {
                try {
                    if (ModList.get() != null && ModList.get().isLoaded("luckperms")) {
                        luckPerms = LuckPermsProvider.get();
                    }
                } catch (RuntimeException | LinkageError notReady) {
                    return null;
                }
            }
            return luckPerms;
        }
    }
}
