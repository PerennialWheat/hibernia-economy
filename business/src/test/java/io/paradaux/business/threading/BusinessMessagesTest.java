package io.paradaux.business.threading;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import net.minecraft.server.level.ServerPlayer;
import io.paradaux.hibernia.framework.i18n.Message;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BusinessMessagesTest implements io.paradaux.hibernia.testsupport.MinecraftTest {
    @Test
    void workerDefersResolutionRenderingAndDeliveryAndSnapshotsArguments() {
        Message delegate = mock(Message.class);
        var scheduler = mock(HiberniaScheduler.class);
        List<Runnable> pending = new ArrayList<>();
        doAnswer(call -> pending.add(call.getArgument(0))).when(scheduler).runSync(any());
        var messages = new BusinessMessages(delegate, new MainThreadAccess(scheduler));
        UUID uuid = UUID.randomUUID();
        var player = mock(ServerPlayer.class);
        var recipient = UUID.randomUUID();
        when(player.getUUID()).thenReturn(recipient);
        var recipients = new ArrayList<>(List.of(player));
        Object[] values = {"name", "original"};
        messages.send(uuid, "direct", values);
        messages.send(recipients, "roster", values);
        messages.broadcast("broadcast", values);
        verifyNoInteractions(delegate);
        values[1] = "changed";
        recipients.clear();
        assertThat(pending).hasSize(3);
        pending.forEach(Runnable::run);
        verify(delegate).send(uuid, "direct", "name", "original");
        verify(delegate).send(recipient, "roster", "name", "original");
        verify(delegate).broadcast("broadcast", "name", "original");
    }

    @Test
    void serverThreadDeliversInlineButReloadStaysOnCaller() {
        var delegate = mock(Message.class);
        var scheduler = mock(HiberniaScheduler.class);
        doAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            return null;
        }).when(scheduler).runSync(any());
        var messages = new BusinessMessages(delegate, new MainThreadAccess(scheduler));
        var player = mock(ServerPlayer.class);
        messages.send(player, "hello");
        verify(delegate).send(player, "hello");
        messages.reload();
        verify(delegate).reload();
        verify(scheduler).runSync(any());
    }
}
