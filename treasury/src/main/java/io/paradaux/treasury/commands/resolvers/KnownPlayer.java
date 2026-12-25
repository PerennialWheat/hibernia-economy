package io.paradaux.treasury.commands.resolvers;

import java.util.UUID;
import io.paradaux.treasury.commands.PlayerLookup;
import net.minecraft.server.level.ServerPlayer;

/** A player the economy knows: a stable UUID and the name to show for them. */
public final class KnownPlayer {

    private final UUID uuid;
    private final String name;

    public KnownPlayer(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
    }

    public UUID getUniqueId() {
        return uuid;
    }

    public String getName() {
        return name;
    }

    /** The online player, or {@code null} when they are not online. */
    public ServerPlayer getPlayer() {
        return PlayerLookup.online(uuid);
    }
}
