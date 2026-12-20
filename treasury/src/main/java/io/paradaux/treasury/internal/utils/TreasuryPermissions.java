package io.paradaux.treasury.internal.utils;

import io.paradaux.hibernia.framework.platform.PermissionChecker;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;

/** Combines the framework's op/default-true rules with an optional permissions backend. */
public final class TreasuryPermissions {

    private TreasuryPermissions() {}

    public static PermissionChecker create(Set<String> defaultTruePermissions, GroupResolver groupResolver) {
        PermissionChecker defaults = PermissionChecker.defaults(defaultTruePermissions);
        return (source, permission) -> {
            if (defaults.has(source, permission)) {
                return true;
            }
            ServerPlayer player = source.getPlayer();
            return player != null && groupResolver.hasPermission(player.getUUID(), permission);
        };
    }
}
