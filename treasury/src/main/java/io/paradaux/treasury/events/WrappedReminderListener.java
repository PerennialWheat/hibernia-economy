package io.paradaux.treasury.events;

import com.google.inject.Inject;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.minecraft.server.level.ServerPlayer;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.services.WrappedService;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Tells a player at login that their Wrapped is ready (PAR-654). Registered always and does nothing
 * while the {@code treasury.wrapped} flag is off.
 */
public class WrappedReminderListener {

    /** Three seconds, so the message does not scroll away with the join spam. */
    static final long DELAY_TICKS = 60L;

    private final HiberniaScheduler scheduler;
    private final Message message;
    private final FeatureFlagApi flags;
    private final WrappedService wrapped;

    @Inject
    public WrappedReminderListener(HiberniaScheduler scheduler, Message message, FeatureFlagApi flags, WrappedService wrapped) {
        this.scheduler = scheduler;
        this.message = message;
        this.flags = flags;
        this.wrapped = wrapped;
    }

    @SubscribeEvent
    public void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer joined)) return;
        schedule(joined.getUUID());
    }

    void schedule(UUID playerUuid) {
        if (!flags.isEnabled(WrappedService.FLAG)) {
            return;
        }
        scheduler.runLater(DELAY_TICKS, () -> remind(playerUuid));
    }

    void remind(UUID playerUuid) {
        // Checked again: the flag can change during the delay.
        if (!flags.isEnabled(WrappedService.FLAG)) {
            return;
        }
        try {
            OptionalInt edition = wrapped.pendingReminder(playerUuid);
            if (edition.isPresent()) {
                message.send(playerUuid, "treasury.wrapped.reminder", "year", edition.getAsInt());
            }
        } catch (RuntimeException e) {
            // Best-effort: a reminder must never surface as an uncaught async scheduler error.
            java.util.logging.Logger.getLogger("Treasury").warning("Could not check the Wrapped reminder for " + playerUuid + ": " + e);
        }
    }
}
