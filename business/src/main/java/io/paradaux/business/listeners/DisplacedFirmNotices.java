package io.paradaux.business.listeners;

import com.google.inject.Inject;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.minecraft.server.level.ServerPlayer;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import com.google.inject.Singleton;
import io.paradaux.business.services.DisplacedFirmService;
import io.paradaux.business.services.OnlineRosterCache;
import io.paradaux.business.threading.BusinessMessages;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Tells a proprietor, when they next join, that their firm was renamed because a player took its
 * name (PAR-501). The proprietor is usually offline when it happens, so the online notification is
 * not enough. {@link DisplacedFirmService} asks the database nothing unless the namespace is enforced.
 */
@Singleton
public class DisplacedFirmNotices {
    private static final Logger LOG = Logger.getLogger(DisplacedFirmNotices.class.getName());

    private final HiberniaScheduler scheduler;
    private final DisplacedFirmService displaced;
    private final BusinessMessages messages;
    private final OnlineRosterCache roster;

    @Inject
    public DisplacedFirmNotices(
            HiberniaScheduler scheduler, DisplacedFirmService displaced, BusinessMessages messages, OnlineRosterCache roster) {
        this.scheduler = scheduler;
        this.displaced = displaced;
        this.messages = messages;
        this.roster = roster;
    }

    @SubscribeEvent
    public void join(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer joined)) return;
        UUID player = joined.getUUID();
        scheduler.runLater(40L, () -> notice(player));
    }

    void notice(UUID player) {
        if (!roster.snapshot().contains(player)) return;
        try {
            for (var firm : displaced.renamedFirmsOf(player)) {
                messages.send(
                        player,
                        DisplacedFirmService.RENAMED_MESSAGE_KEY,
                        "old",
                        firm.getEventName(),
                        "new",
                        firm.getDisplayName(),
                        "player",
                        firm.getPlayerName());
            }
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not check renamed firms for " + player, e);
        }
    }
}
