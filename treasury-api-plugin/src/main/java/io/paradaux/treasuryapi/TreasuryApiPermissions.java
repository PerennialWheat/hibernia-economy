package io.paradaux.treasuryapi;

import io.paradaux.hibernia.framework.platform.PermissionChecker;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.ContextManager;
import net.luckperms.api.model.user.User;
import net.luckperms.api.query.QueryOptions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Op/default-true rules plus optional LuckPerms node checks for /treasuryapi. */
final class TreasuryApiPermissions {

    private static final Set<String> DEFAULT_TRUE = Set.of(
            "treasuryapi.command",
            "treasuryapi.personal.issue", "treasuryapi.personal.list",
            "treasuryapi.personal.reissue", "treasuryapi.personal.revoke",
            "treasuryapi.business.issue", "treasuryapi.business.list",
            "treasuryapi.business.reissue", "treasuryapi.business.revoke",
            "treasuryapi.government.list", "treasuryapi.government.revoke",
            "treasuryapi.ui.link", "treasuryapi.ui.sync", "treasuryapi.ui.resetpassword");

    private static final PermissionChecker DEFAULTS = PermissionChecker.defaults(DEFAULT_TRUE);
    private static volatile LuckPerms luckPerms;
    private static volatile boolean checked;

    private TreasuryApiPermissions() {}

    static PermissionChecker create() {
        return (source, permission) -> {
            if (DEFAULTS.has(source, permission)) return true;
            ServerPlayer player = source.getPlayer();
            return player != null && luckPermsHas(player.getUUID(), permission);
        };
    }

    private static boolean luckPermsHas(UUID uuid, String permission) {
        LuckPerms lp = luckPerms();
        if (lp == null || uuid == null || permission == null || permission.isBlank()) return false;
        User user = lp.getUserManager().getUser(uuid);
        if (user == null) return false;
        QueryOptions options = user.getQueryOptions();
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ServerPlayer player = server == null ? null : server.getPlayerList().getPlayer(uuid);
        ContextManager contextManager = lp.getContextManager();
        if (player != null && contextManager != null) {
            QueryOptions contextual = contextManager.getQueryOptions(player);
            if (contextual != null) options = contextual;
        }
        return user.getCachedData().getPermissionData(options)
                .checkPermission(permission.toLowerCase(Locale.ROOT)).asBoolean();
    }

    private static LuckPerms luckPerms() {
        LuckPerms current = luckPerms;
        if (current != null) return current;
        if (checked) return null;
        synchronized (TreasuryApiPermissions.class) {
            if (!checked) {
                try {
                    if (ModList.get() != null && ModList.get().isLoaded("luckperms")) {
                        luckPerms = LuckPermsProvider.get();
                    }
                } catch (RuntimeException | LinkageError notReady) {
                    luckPerms = null;
                }
                checked = true;
            }
            return luckPerms;
        }
    }
}
