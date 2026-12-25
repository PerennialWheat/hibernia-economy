package io.paradaux.treasury.commands;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.internal.model.wrapped.WrappedEdition;
import io.paradaux.treasury.internal.model.wrapped.WrappedRecap;
import io.paradaux.treasury.services.WrappedService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WrappedCommandTest {

    @Mock
    Message message;

    @Mock
    FeatureFlagApi flags;

    @Mock
    WrappedService wrapped;

    @Mock
    HiberniaScheduler scheduler;

    private final UUID uuid = UUID.randomUUID();
    private WrappedCommand command;

    @BeforeEach
    void setUp() {
        command = new WrappedCommand(scheduler, message, flags, wrapped);
    }

    private static WrappedEdition edition() {
        WrappedRecap recap = new WrappedRecap(List.of(new WrappedRecap.Screen(
                "Your 2026", List.of(List.of(new WrappedRecap.Segment("hi", WrappedRecap.Style.PLAIN))))));
        return new WrappedEdition(2026, recap);
    }

    @Test
    void flagOffRepliesUnavailableAndDoesNothingElse() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(false);

        command.show(uuid, 1);

        verify(message).send(uuid, "treasury.wrapped.disabled");
        verifyNoInteractions(wrapped, scheduler);
    }

    @Test
    void noUsableRowRepliesNone() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(wrapped.open(uuid)).thenReturn(Optional.empty());

        command.show(uuid, 1);

        verify(message).send(uuid, "treasury.wrapped.none");
        verifyNoInteractions(scheduler);
    }

    @Test
    void rowPresentSchedulesDisplayAndSkipsDisconnectedPlayer() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(wrapped.open(uuid)).thenReturn(Optional.of(edition()));

        command.show(uuid, 1);

        // Nothing is opened until the scheduled main-thread task runs.
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runSync(task.capture());
        try (var lookup = org.mockito.Mockito.mockStatic(PlayerLookup.class)) {
            task.getValue().run();
            lookup.verify(() -> PlayerLookup.online(uuid));
        }
        verifyNoInteractions(message);
    }
}
