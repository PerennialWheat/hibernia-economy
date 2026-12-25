package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.localisation.MessageKeys;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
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
import java.util.UUID;

/**
 * Permission checks matching Paper's command nodes: operators (permission level 2+, which includes
 * the server console) pass every check; other players need the LuckPerms node (realty.command.*,
 * realty.bypass.*, realty.tag.*). Unregistered nodes default to OP, as they do on Paper.
 */
public final class Permissions {

    private static volatile LuckPerms luckPerms;

    private Permissions() {
    }

    public static boolean isAdmin(CommandSourceStack source) {
        return source.hasPermission(2) || (source.getPlayer() != null && luckPermsHas(source.getPlayer().getUUID(), "realty.admin"));
    }

    /** Whether the source holds {@code node}. Console and operators always do. */
    public static boolean has(CommandSourceStack source, String node) {
        if (source.hasPermission(2)) {
            return true;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return true; // console / command blocks
        }
        return luckPermsHas(player.getUUID(), node);
    }

    /** A tag permission with its configured default (OP, TRUE or FALSE). */
    public static boolean hasWithDefault(CommandSourceStack source, String node,
                                         io.github.md5sha256.realty.settings.TagPermission.PermissionDefault fallback) {
        if (source.hasPermission(2)) {
            return true;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return true;
        }
        Boolean explicit = luckPermsValue(player.getUUID(), node);
        if (explicit != null) {
            return explicit;
        }
        return fallback == io.github.md5sha256.realty.settings.TagPermission.PermissionDefault.TRUE;
    }

    /** For command nodes with default OP: true for operators/console, else the LuckPerms value. */
    public static boolean node(CommandSourceStack source, String node) {
        return has(source, node);
    }

    /** Sends a failure and returns false when the source does not hold the node. */
    public static boolean require(CommandSourceStack source, String node, String what) {
        if (has(source, node)) {
            return true;
        }
        fail(source, MessageKeys.COMMON_NO_PERMISSION_ACTION, what);
        return false;
    }

    public static boolean requireAdmin(CommandSourceStack source, String what) {
        if (isAdmin(source)) {
            return true;
        }
        fail(source, MessageKeys.COMMON_NEED_OPERATOR, what);
        return false;
    }

    private static void fail(CommandSourceStack source, String key, String action) {
        Realty realty = Realty.instance();
        if (realty != null) {
            source.sendFailure(AdventureSupport.toVanilla(realty.messages().messageFor(key,
                    Placeholder.unparsed("action", action))));
            return;
        }
        String text = MessageKeys.COMMON_NEED_OPERATOR.equals(key)
                ? "You need operator permission to " + action + "."
                : "You do not have permission to " + action + ".";
        source.sendFailure(net.minecraft.network.chat.Component.literal(text));
    }

    public static boolean luckPermsHas(UUID uuid, String permission) {
        Boolean value = luckPermsValue(uuid, permission);
        return value != null && value;
    }

    /** The explicit LuckPerms value for the node, or null when LuckPerms is unavailable. */
    public static Boolean luckPermsValue(UUID uuid, String permission) {
        LuckPerms lp = luckPerms();
        if (lp == null || uuid == null || permission == null || permission.isBlank()) {
            return null;
        }
        try {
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
            return user.getCachedData().getPermissionData(options)
                    .checkPermission(permission.toLowerCase(Locale.ROOT)).asBoolean();
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    private static LuckPerms luckPerms() {
        LuckPerms current = luckPerms;
        if (current != null) {
            return current;
        }
        synchronized (Permissions.class) {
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

    private static ServerPlayer onlinePlayer(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : server.getPlayerList().getPlayer(uuid);
    }
}
