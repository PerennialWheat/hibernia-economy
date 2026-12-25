package io.paradaux.treasury.services;

import java.util.Set;
import java.util.UUID;

/**
 * Resolves player group membership and permission nodes for Treasury.
 *
 * <p>The base NeoForge port uses a no-op implementation; when a supported
 * permissions mod (currently LuckPerms) is installed, an adapter resolves
 * group-based account access, salary groups, AFK contexts and permission nodes.
 */
public interface GroupResolver {

    /** All effective groups for the player, including inherited groups. */
    Set<String> getGroups(UUID uuid);

    /** Whether the named group exists in the permission backend. */
    boolean isKnownGroup(String group);

    /** Whether the player has the given context key/value (for example {@code afk=true}). */
    boolean isAfk(UUID uuid, String contextKey, String contextValue);

    /** Whether the player has the given permission node. */
    boolean hasPermission(UUID uuid, String permission);

    /** Use command defaults only when the backend has no explicit decision. */
    default boolean hasPermission(UUID uuid, String permission, boolean fallback) {
        return fallback || hasPermission(uuid, permission);
    }

    /** Whether the underlying permissions backend is available. */
    boolean isAvailable();
}
