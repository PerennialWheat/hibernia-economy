package io.paradaux.business.platform;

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

/**
 * Permission checks for the NeoForge port: op/default-true rules from the framework
 * combined with an optional LuckPerms NeoForge backend (same model as Treasury).
 */
public final class BusinessPermissions {

    private static final Set<String> DEFAULT_TRUE = Set.of(
            "business.use", "business.menu", "business.help", "business.pay", "business.create",
            "business.disband", "business.info", "business.list", "business.baltop",
            "business.list.other", "business.list.all", "business.finance", "business.sales",
            "business.sales.export", "business.sales.toggle", "business.chat", "business.tax.info",
            "business.attribute.hq", "business.attribute.discord", "business.staff.fire",
            "business.staff.resign", "business.staff.promote", "business.staff.demote",
            "business.staff.list", "business.staff.offer", "business.staff.offer.rescind",
            "business.staff.offer.accept", "business.staff.offer.reject",
            "business.staff.role.create", "business.staff.role.delete", "business.staff.role.rename",
            "business.staff.role.list", "business.staff.role.permission.add",
            "business.staff.role.permission.remove", "business.staff.role.permission.list",
            "business.transfer.begin", "business.transfer.confirm", "business.transfer.cancel",
            "business.transfer.complete", "business.transfer.reject", "business.account.alias",
            "business.account.create", "business.account.list", "business.account.setdefault",
            "business.account.archive", "business.account.sync", "business.account.members",
            "business.account.authorizers", "business.account.finance",
            "business.debit.propose", "business.debit.charge", "business.debit.cancel",
            "business.debit.accept", "business.debit.reject", "business.debit.pay", "business.debit.list");

    private static final PermissionChecker DEFAULTS = PermissionChecker.defaults(DEFAULT_TRUE);

    private static volatile LuckPerms luckPerms;
    private static volatile boolean luckPermsChecked;

    private BusinessPermissions() {}

    public static PermissionChecker create() {
        return (source, permission) -> {
            if (DEFAULTS.has(source, permission)) {
                return true;
            }
            ServerPlayer player = source.getPlayer();
            return player != null && luckPermsHas(player.getUUID(), permission);
        };
    }

    public static boolean has(ServerPlayer player, String permission) {
        if (player == null || permission == null || permission.isBlank()) {
            return false;
        }
        return has(player.createCommandSourceStack(), permission);
    }

    public static boolean has(CommandSourceStack source, String permission) {
        if (DEFAULTS.has(source, permission)) {
            return true;
        }
        ServerPlayer player = source.getPlayer();
        return player != null && luckPermsHas(player.getUUID(), permission);
    }

    public static boolean luckPermsHas(UUID uuid, String permission) {
        LuckPerms lp = luckPerms();
        if (lp == null || uuid == null || permission == null || permission.isBlank()) {
            return false;
        }
        User user = lp.getUserManager().getUser(uuid);
        if (user == null) {
            return false;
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
        return user.getCachedData()
                .getPermissionData(options)
                .checkPermission(permission.toLowerCase(Locale.ROOT))
                .asBoolean();
    }

    private static LuckPerms luckPerms() {
        LuckPerms current = luckPerms;
        if (current != null) {
            return current;
        }
        if (luckPermsChecked) {
            return null;
        }
        synchronized (BusinessPermissions.class) {
            if (!luckPermsChecked) {
                try {
                    if (ModList.get() != null && ModList.get().isLoaded("luckperms")) {
                        luckPerms = LuckPermsProvider.get();
                    }
                } catch (RuntimeException | LinkageError notReady) {
                    luckPerms = null;
                }
                luckPermsChecked = true;
            }
            return luckPerms;
        }
    }

    private static ServerPlayer onlinePlayer(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : server.getPlayerList().getPlayer(uuid);
    }
}
