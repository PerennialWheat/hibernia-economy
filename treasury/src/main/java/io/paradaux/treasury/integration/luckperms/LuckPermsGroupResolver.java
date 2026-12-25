package io.paradaux.treasury.integration.luckperms;

import io.paradaux.treasury.services.GroupResolver;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.ContextManager;
import net.luckperms.api.context.ImmutableContextSet;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import net.luckperms.api.query.QueryOptions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * LuckPerms-backed resolver. Loaded reflectively by
 * {@link io.paradaux.treasury.services.impl.GroupResolvers} only when the
 * LuckPerms mod is present, so Treasury has no hard runtime dependency on it.
 */
public final class LuckPermsGroupResolver implements GroupResolver {

    private volatile LuckPerms luckPerms;

    @Override
    public Set<String> getGroups(UUID uuid) {
        LuckPerms lp = luckPerms();
        if (lp == null || uuid == null) {
            return Set.of();
        }
        User user = lp.getUserManager().getUser(uuid);
        if (user == null) {
            return Set.of();
        }
        return user.getInheritedGroups(user.getQueryOptions()).stream()
                .map(Group::getName)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public boolean isKnownGroup(String group) {
        LuckPerms lp = luckPerms();
        if (lp == null || group == null) {
            return true;
        }
        return lp.getGroupManager().getGroup(group.toLowerCase(Locale.ROOT)) != null;
    }

    @Override
    public boolean isAfk(UUID uuid, String contextKey, String contextValue) {
        LuckPerms lp = luckPerms();
        if (lp == null || uuid == null || contextKey == null || contextValue == null) {
            return false;
        }
        ServerPlayer player = onlinePlayer(uuid);
        if (player == null) {
            return false;
        }
        ContextManager contextManager = lp.getContextManager();
        if (contextManager == null) {
            return false;
        }
        ImmutableContextSet contexts = contextManager.getContext(player);
        return contexts != null && contexts.contains(contextKey, contextValue);
    }

    @Override
    public boolean hasPermission(UUID uuid, String permission) {
        return hasPermission(uuid, permission, false);
    }

    @Override
    public boolean hasPermission(UUID uuid, String permission, boolean fallback) {
        LuckPerms lp = luckPerms();
        if (lp == null || uuid == null || permission == null || permission.isBlank()) {
            return fallback;
        }
        User user = lp.getUserManager().getUser(uuid);
        if (user == null) {
            return fallback;
        }
        QueryOptions options = user.getQueryOptions();
        ServerPlayer player = onlinePlayer(uuid);
        ContextManager contextManager = lp.getContextManager();
        if (player != null && contextManager != null) {
            QueryOptions contextual = contextManager.getQueryOptions(player);
            if (contextual != null) {
                options = contextual;
            }
        }
        // LuckPerms stores permission nodes lower-case; normalise before querying.
        var result = user.getCachedData().getPermissionData(options)
                .checkPermission(permission.toLowerCase(Locale.ROOT));
        return result == net.luckperms.api.util.Tristate.UNDEFINED ? fallback : result.asBoolean();
    }

    @Override
    public boolean isAvailable() {
        return luckPerms() != null;
    }

    private LuckPerms luckPerms() {
        LuckPerms current = luckPerms;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (luckPerms == null) {
                try {
                    luckPerms = LuckPermsProvider.get();
                } catch (RuntimeException | LinkageError notReady) {
                    // LuckPerms registers its API during startup; try again on the next call.
                    return null;
                }
            }
            return luckPerms;
        }
    }

    private static ServerPlayer onlinePlayer(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : server.getPlayerList().getPlayer(uuid);
    }
}
