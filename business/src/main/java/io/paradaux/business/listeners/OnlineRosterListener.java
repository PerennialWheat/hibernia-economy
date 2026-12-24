package io.paradaux.business.listeners;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.services.FirmPlayerNameIndex;
import io.paradaux.business.services.FirmSuggestionCache;
import io.paradaux.business.services.OnlineRosterCache;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** Maintains the online roster, firm-name suggestions and player name index on login/logout. */
@Singleton
public class OnlineRosterListener {

    private final OnlineRosterCache roster;
    private final FirmSuggestionCache firmNames;
    private final FirmPlayerNameIndex playerNames;

    @Inject
    public OnlineRosterListener(
            OnlineRosterCache roster, FirmSuggestionCache firmNames, FirmPlayerNameIndex playerNames) {
        this.roster = roster;
        this.firmNames = firmNames;
        this.playerNames = playerNames;
    }

    @SubscribeEvent
    public void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        roster.add(player.getUUID());
        firmNames.warm(player.getUUID());
        playerNames.record(player.getUUID(), player.getGameProfile().getName());
    }

    @SubscribeEvent
    public void onQuit(PlayerEvent.PlayerLoggedOutEvent event) {
        roster.remove(event.getEntity().getUUID());
    }
}
