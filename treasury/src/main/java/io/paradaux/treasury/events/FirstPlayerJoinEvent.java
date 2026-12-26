package io.paradaux.treasury.events;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.services.LedgerService;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** NeoForge port: funds a player's personal account on first join. */
public class FirstPlayerJoinEvent {

    private final LedgerService ledgerService;
    private final HiberniaScheduler scheduler;

    @Inject
    public FirstPlayerJoinEvent(LedgerService ledgerService, HiberniaScheduler scheduler) {
        this.ledgerService = ledgerService;
        this.scheduler = scheduler;
    }

    @SubscribeEvent
    public void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var uuid = player.getUUID();
        scheduler.runAsync(() -> {
            try {
                ledgerService.resolveOrCreatePersonal(uuid);
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(FirstPlayerJoinEvent.class)
                        .warn("Could not create the personal account for {}", uuid, failure);
            }
        });
    }
}
