package io.paradaux.treasury.events;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.*;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.services.LedgerService;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class FirstPlayerJoinEventTest implements io.paradaux.hibernia.testsupport.MinecraftTest {
    @Test
    void failureInTheAsyncAccountCreationIsLoggedAtWarningAndDoesNotEscape() {
        UUID uuid = UUID.randomUUID();
        var scheduler = mock(HiberniaScheduler.class);
        var player = mock(ServerPlayer.class);
        var ledgerService = mock(LedgerService.class);
        when(player.getUUID()).thenReturn(uuid);
        var failure = new IllegalStateException("db down");
        doThrow(failure).when(ledgerService).resolveOrCreatePersonal(uuid);

        new FirstPlayerJoinEvent(ledgerService, scheduler).onJoin(new PlayerEvent.PlayerLoggedInEvent(player));
        var work = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runAsync(work.capture());
        verifyNoInteractions(ledgerService);
        var logger = mock(Logger.class);
        try (var factory = mockStatic(LoggerFactory.class)) {
            factory.when(() -> LoggerFactory.getLogger(FirstPlayerJoinEvent.class)).thenReturn(logger);
            assertThatCode(work.getValue()::run).doesNotThrowAnyException();
            verify(ledgerService).resolveOrCreatePersonal(uuid);
            verify(logger).warn("Could not create the personal account for {}", uuid, failure);
        }
    }
}
