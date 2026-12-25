package io.paradaux.treasury.commands.resolvers;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.treasury.services.PlayerDirectoryService;
import io.paradaux.treasury.commands.PlayerLookup;

/**
 * The one lookup commands use to turn a typed player name into a player the economy
 * knows: online players first, then the economy's player directory, so a name
 * that has aged out of the usercache (or a Bedrock name that was never cached) still
 * resolves (PAR-150, ADT-252).
 *
 * <p>The directory read is a database query. Call this only from an {@code @Async}
 * command handler or another off-main-thread context.
 */
@Singleton
public class KnownPlayerLookup {

    private final PlayerDirectoryService playerDirectory;

    @Inject
    public KnownPlayerLookup(PlayerDirectoryService playerDirectory) {
        this.playerDirectory = playerDirectory;
    }

    /** The known player for a typed name, or {@code null} if neither source knows it. */
    public KnownPlayer find(PlayerName typed) {
        return typed == null ? null : find(typed.value());
    }

    public KnownPlayer find(String name) {
        if (name == null || name.isBlank()) return null;
        return PlayerLookup.resolve(name, playerDirectory)
                .map(player -> new KnownPlayer(player.uuid(), player.name())).orElse(null);
    }
}
