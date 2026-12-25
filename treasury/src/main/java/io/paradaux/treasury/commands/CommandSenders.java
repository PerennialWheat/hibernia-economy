package io.paradaux.treasury.commands;

import io.paradaux.treasury.internal.utils.TreasuryConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/** Shared command-source/UUID idioms used across the treasury command layer (NeoForge port). */
final class CommandSenders {

    private CommandSenders() {}

    /** The initiator UUID to attribute an action to: the player's UUID, or the virtual console initiator. */
    static UUID actorOf(CommandSourceStack sender) {
        ServerPlayer player = sender.getPlayer();
        return player != null ? player.getUUID() : TreasuryConstants.VIRTUAL_TREASURY_INITIATOR;
    }

    /** A player's current name for the given UUID, falling back to the UUID string. */
    static String resolvePlayerName(UUID uuid) {
        if (uuid == null) return "—";
        return PlayerLookup.nameOf(uuid, uuid.toString());
    }
}
