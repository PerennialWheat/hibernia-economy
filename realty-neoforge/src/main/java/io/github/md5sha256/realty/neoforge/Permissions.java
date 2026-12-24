package io.github.md5sha256.realty.neoforge;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

/**
 * Minimal permission checks for the NeoForge port. Operators (permission level 2+, which includes
 * the server console) hold every Realty permission, including the admin bypass used for
 * conflict-of-interest checks. LuckPerms' NeoForge permission levels feed into
 * {@link CommandSourceStack#hasPermission(int)}, so LuckPerms-managed operators work too.
 */
public final class Permissions {

    private Permissions() {
    }

    public static boolean isAdmin(CommandSourceStack source) {
        return source.hasPermission(2);
    }

    /** Sends a failure and returns false when the source is not an operator. */
    public static boolean requireAdmin(CommandSourceStack source, String what) {
        if (isAdmin(source)) {
            return true;
        }
        source.sendFailure(Component.literal("You need operator permission to " + what + "."));
        return false;
    }

    public static void info(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }

    public static void error(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
    }
}
