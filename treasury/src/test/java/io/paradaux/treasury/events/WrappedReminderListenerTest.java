package io.paradaux.treasury.events;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.services.WrappedService;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WrappedReminderListenerTest {

    @Mock
    Message message;

    @Mock
    FeatureFlagApi flags;

    @Mock
    WrappedService wrapped;

    @Mock
    HiberniaScheduler scheduler;

    private final UUID uuid = UUID.randomUUID();
    private WrappedReminderListener listener;

    @BeforeEach
    void setUp() {
        listener = new WrappedReminderListener(scheduler, message, flags, wrapped);
    }


    @Test
    void joinWithFlagOffSchedulesNothing() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(false);

        listener.schedule(uuid);

        verifyNoInteractions(scheduler, wrapped, message);
    }

    @Test
    void joinWithFlagOnChecksAsynchronouslyAfterThreeSeconds() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(wrapped.pendingReminder(uuid)).thenReturn(OptionalInt.of(2026));

        listener.schedule(uuid);

        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runLater(eq(60L), task.capture());
        verify(wrapped, never()).pendingReminder(any());
        task.getValue().run();
        verify(message).send(uuid, "treasury.wrapped.reminder", "year", 2026);
    }

    @Test
    void noPendingRecapSendsNothing() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(wrapped.pendingReminder(uuid)).thenReturn(OptionalInt.empty());

        listener.remind(uuid);

        verify(wrapped).pendingReminder(uuid);
        verifyNoInteractions(message);
    }

    @Test
    void flagSwitchedOffDuringTheDelaySendsNothingAndDoesNotQuery() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(false);

        listener.remind(uuid);

        verifyNoInteractions(wrapped, message);
    }

    @Test
    void failureIsLoggedNotThrown() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(wrapped.pendingReminder(uuid)).thenThrow(new IllegalStateException("db down"));

        listener.remind(uuid);

        verifyNoInteractions(message);
    }
}
