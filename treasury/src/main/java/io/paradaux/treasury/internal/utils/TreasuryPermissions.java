package io.paradaux.treasury.internal.utils;

import io.paradaux.hibernia.framework.platform.PermissionChecker;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;
import java.util.UUID;

/** Combines the framework's op/default-true rules with an optional permissions backend. */
public final class TreasuryPermissions {

    // These nodes require a grant even for operators. Console has its own vanilla level gate.
    private static final Set<String> EXPLICIT_ONLY = Set.of(
            "treasury.gov.*", "treasury.gov.account.create", "treasury.gov.account.list",
            "treasury.gov.account.view", "treasury.gov.account.transfer", "treasury.gov.account.manage",
            "treasury.gov.fine.view");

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
        return player == null ? fallback : resolver.hasPermission(player, permission,
                fallback && (permission == null || !EXPLICIT_ONLY.contains(permission)));
    }
}
