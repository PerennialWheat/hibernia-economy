package io.paradaux.treasury.internal.utils;

import io.paradaux.hibernia.framework.platform.PermissionChecker;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;
import java.util.UUID;

/** Combines the framework's op/default-true rules with an optional permissions backend. */
public final class TreasuryPermissions {

    private TreasuryPermissions() {}

    public static PermissionChecker create(Set<String> defaultTruePermissions, GroupResolver groupResolver) {
        PermissionChecker defaults = PermissionChecker.defaults(defaultTruePermissions);
        return (source, permission) -> {
            boolean fallback = defaults.has(source, permission);
            ServerPlayer player = source.getPlayer();
            return allowed(groupResolver, player == null ? null : player.getUUID(), permission, fallback);
        };
    }

    static boolean allowed(GroupResolver resolver, UUID player, String permission, boolean fallback) {
        return player == null ? fallback : resolver.hasPermission(player, permission, fallback);
    }
}
