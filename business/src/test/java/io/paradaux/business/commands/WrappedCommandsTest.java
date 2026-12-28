package io.paradaux.business.commands;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.paradaux.business.commands.resolvers.FirmName;
import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.internal.model.wrapped.WrappedEdition;
import io.paradaux.business.internal.model.wrapped.WrappedRecap;
import io.paradaux.business.services.FirmService;
import io.paradaux.business.services.WrappedService;
import io.paradaux.business.services.WrappedService.FirmWrapped;
import io.paradaux.business.threading.BusinessMessages;
import io.paradaux.treasury.api.FeatureFlagApi;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WrappedCommandsTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    @Mock
    BusinessMessages message;

    @Mock
    FeatureFlagApi flags;

    @Mock
    WrappedService wrapped;

    @Mock
    FirmService firms;

    @Mock
    FirmWrappedBook book;

    @Mock
    ServerPlayer player;

    @Mock
    HiberniaScheduler scheduler;

    private final UUID uuid = UUID.randomUUID();
    private WrappedCommands command;

    @BeforeEach
    void setUp() {
        command = new WrappedCommands(scheduler, message, flags, wrapped, firms, book);
    }

    private static FirmWrapped recap(int firmId, String name) {
        WrappedRecap recap = new WrappedRecap(List.of(new WrappedRecap.Screen(
                "Acme 2026", List.of(List.of(new WrappedRecap.Segment("hi", WrappedRecap.Style.PLAIN))))));
        return new FirmWrapped(firmId, name, new WrappedEdition(2026, recap));
    }

    private static Firm firm(int id) {
        Firm firm = new Firm();
        firm.setFirmId(id);
        return firm;
    }

    private void mainThreadTaskRuns(boolean online) {
        when(player.hasDisconnected()).thenReturn(!online);
    }

    private void runScheduledTask() {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runSync(task.capture());
        task.getValue().run();
    }

    @Test
    void flagOffRepliesUnavailableAndDoesNothingElse() {
        when(flags.isEnabled("business.wrapped")).thenReturn(false);

        command.wrapped(player);
        command.wrapped(player, new FirmName("Acme"));

        verify(message, org.mockito.Mockito.times(2)).send(player, "business.wrapped.disabled");
        verifyNoInteractions(wrapped, firms, book, scheduler);
    }

    @Test
    void withoutAnArgumentAndWithoutRecapsSaysSo() {
        when(flags.isEnabled("business.wrapped")).thenReturn(true);
        when(player.getUUID()).thenReturn(uuid);
        when(wrapped.available(uuid)).thenReturn(List.of());

        command.wrapped(player);

        verify(message).send(player, "business.wrapped.none-yours");
        verifyNoInteractions(book, scheduler);
    }

    @Test
    void withoutAnArgumentAndOneRecapOpensIt() {
        when(flags.isEnabled("business.wrapped")).thenReturn(true);
        when(player.getUUID()).thenReturn(uuid);
        mainThreadTaskRuns(true);
        when(wrapped.available(uuid)).thenReturn(List.of(recap(7, "Acme")));
        when(wrapped.open(uuid, 7)).thenReturn(Optional.of(recap(7, "Acme")));

        command.wrapped(player);

        runScheduledTask();
        verify(book).open(eq(player), any(), any());
    }

    @Test
    void withoutAnArgumentAndSeveralRecapsListsThemWithClickableIds() {
        when(flags.isEnabled("business.wrapped")).thenReturn(true);
        when(player.getUUID()).thenReturn(uuid);
        when(wrapped.available(uuid)).thenReturn(List.of(recap(7, "Acme"), recap(9, "Bolt Co")));

        command.wrapped(player);

        verify(message).send(player, "business.wrapped.choose");
        verify(message).send(player, "business.wrapped.choose.line", "firm", "Acme", "firmId", 7);
        verify(message).send(player, "business.wrapped.choose.line", "firm", "Bolt Co", "firmId", 9);
        verify(wrapped, never()).open(any(), org.mockito.ArgumentMatchers.anyInt());
        verifyNoInteractions(book);
    }

    @Test
    void namedFirmOpensTheBookOnTheMainThreadOnFirstPage() {
        when(flags.isEnabled("business.wrapped")).thenReturn(true);
        when(player.getUUID()).thenReturn(uuid);
        mainThreadTaskRuns(true);
        when(firms.getFirmByNameOrId("Acme")).thenReturn(firm(7));
        when(wrapped.open(uuid, 7)).thenReturn(Optional.of(recap(7, "Acme")));

        command.wrapped(player, new FirmName("Acme"));

        // Nothing is opened until the scheduled main-thread task runs.
        verify(book, never()).open(any(), any(), any());
        runScheduledTask();
        verify(book).open(eq(player), org.mockito.ArgumentMatchers.argThat(
                pages -> pages.getFirst().getString().startsWith("Acme 2026")), any());
        verify(message, never()).send(any(ServerPlayer.class), any());
    }

    @Test
    void unknownFirmAndFirmWithoutAReadableRecapGetTheSameReply() {
        when(flags.isEnabled("business.wrapped")).thenReturn(true);
        when(player.getUUID()).thenReturn(uuid);
        when(firms.getFirmByNameOrId("Nowhere")).thenReturn(null);
        when(firms.getFirmByNameOrId("Acme")).thenReturn(firm(7));
        when(wrapped.open(uuid, 7)).thenReturn(Optional.empty());

        command.wrapped(player, new FirmName("Nowhere"));
        command.wrapped(player, new FirmName("Acme"));

        verify(message, org.mockito.Mockito.times(2)).send(player, "business.wrapped.none");
        verifyNoInteractions(book, scheduler);
    }

    @Test
    void playerWhoLeftBeforeTheMainThreadTaskGetsNoBook() {
        when(flags.isEnabled("business.wrapped")).thenReturn(true);
        when(player.getUUID()).thenReturn(uuid);
        mainThreadTaskRuns(false);
        when(firms.getFirmByNameOrId("Acme")).thenReturn(firm(7));
        when(wrapped.open(uuid, 7)).thenReturn(Optional.of(recap(7, "Acme")));

        command.wrapped(player, new FirmName("Acme"));
        runScheduledTask();

        verify(book, never()).open(any(), any(), any());
    }
}
