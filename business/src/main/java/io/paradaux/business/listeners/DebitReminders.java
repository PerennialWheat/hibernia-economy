package io.paradaux.business.listeners;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.commands.DirectDebitCommands;
import io.paradaux.business.internal.model.directdebit.DirectDebitMandate;
import io.paradaux.business.internal.model.directdebit.DirectDebitStatus;
import io.paradaux.business.services.DirectDebitService;
import io.paradaux.business.services.OnlineRosterCache;
import io.paradaux.business.threading.BusinessMessages;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import lombok.extern.slf4j.Slf4j;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Singleton
public class DebitReminders {
    private final DirectDebitService service;
    private final DirectDebitCommands commands;
    private final BusinessMessages messages;
    private final OnlineRosterCache roster;
    private final HiberniaScheduler scheduler;
    private final ConcurrentHashMap<UUID, Set<Long>> seen = new ConcurrentHashMap<>();

    @Inject
    public DebitReminders(
            DirectDebitService service,
            DirectDebitCommands commands,
            BusinessMessages messages,
            OnlineRosterCache roster,
            HiberniaScheduler scheduler) {
        this.service = service;
        this.commands = commands;
        this.messages = messages;
        this.roster = roster;
        this.scheduler = scheduler;
    }

    @SubscribeEvent
    public void join(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        UUID uuid = player.getUUID();
        scheduler.runLater(40L, () -> remind(uuid));
    }

    @SubscribeEvent
    public void quit(PlayerEvent.PlayerLoggedOutEvent event) {
        seen.remove(event.getEntity().getUUID());
    }

    void remind(UUID player) {
        if (!service.isEnabled() || !roster.snapshot().contains(player)) return;
        var now = LocalDateTime.now(ZoneOffset.UTC);
        var pending = service.listForPayer(player).stream()
                .filter(m -> m.getStatus() == DirectDebitStatus.PENDING
                        && m.getExpiresAt().isAfter(now))
                .toList();
        if (pending.isEmpty()) return;
        messages.send(player, "business.debit.pending", "count", pending.size());
        pending.stream().limit(3).forEach(m -> prompt(player, m));
    }

    public void schedule() {
        scheduler.runTimer(200L, 400L, this::poll);
    }

    void poll() {
        try {
            var online = roster.snapshot();
            if (online.isEmpty() || !service.isEnabled()) return;
            for (var m : service.recentRequests()) {
                UUID player = UUID.fromString(m.getPayerUuid());
                if (online.contains(player)) prompt(player, m);
            }
        } catch (RuntimeException e) {
            log.warn("Could not check new debit proposals", e);
        }
    }

    private void prompt(UUID player, DirectDebitMandate m) {
        if (!seen.computeIfAbsent(player, ignored -> ConcurrentHashMap.newKeySet())
                .add(m.getMandateId())) return;
        messages.send(
                player,
                "business.debit.propose.received",
                "id",
                m.getMandateId(),
                "firm",
                commands.payee(m),
                "terms",
                commands.terms(m),
                "reference",
                m.getReference(),
                "expires",
                m.getExpiresAt().toLocalDate());
    }
}
