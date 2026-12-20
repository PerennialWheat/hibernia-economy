package io.paradaux.treasury.events;

import com.google.inject.Inject;
import io.paradaux.treasury.services.cache.OnlinePlayerRoster;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** NeoForge port: keeps {@link OnlinePlayerRoster} in step with who is actually online. */
public class OnlinePlayerRosterListener {

    private final OnlinePlayerRoster roster;

    @Inject
    public OnlinePlayerRosterListener(OnlinePlayerRoster roster) {
        this.roster = roster;
    }

    @SubscribeEvent
    public void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            roster.add(player.getUUID(), player.getGameProfile().getName());
        }
    }

    @SubscribeEvent
    public void onQuit(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            roster.remove(player.getUUID());
        }
    }
}
