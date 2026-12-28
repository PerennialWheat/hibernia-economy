package io.paradaux.business.chat;

import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.mappers.FirmStaffMapper;
import io.paradaux.business.threading.MainThreadAccess;
import io.paradaux.business.services.FirmService;
import io.paradaux.business.services.FirmStaffService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.ServerChatEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FirmChatPrivacyTest implements io.paradaux.hibernia.testsupport.MinecraftTest {
    private final UUID id = UUID.randomUUID();
    private final ServerPlayer player = mock(ServerPlayer.class);
    private final FirmService firms = mock(FirmService.class);
    private final ExecutorService worker = mock(ExecutorService.class);
    private final MainThreadAccess main = mock(MainThreadAccess.class);
    private final ArrayDeque<Runnable> reads = new ArrayDeque<>();
    private final ArrayDeque<Runnable> deliveries = new ArrayDeque<>();
    private final FirmStaffMapper roster = mock(FirmStaffMapper.class);
    private final FirmChatServiceImpl chat = new FirmChatServiceImpl(firms, mock(FirmStaffService.class),
            Logger.getAnonymousLogger(), () -> 42L, ignored -> false, main, roster, worker);

    @org.junit.jupiter.api.BeforeEach
    void queues() {
        doAnswer(i -> reads.add(i.getArgument(0))).when(worker).execute(any());
        doAnswer(i -> deliveries.add(i.getArgument(0))).when(main).execute(any());
    }

    private ServerChatEvent event() {
        var message = mock(ServerChatEvent.class);
        when(message.getMessage()).thenReturn(Component.literal("private"));
        when(message.getPlayer()).thenReturn(player);
        when(player.getUUID()).thenReturn(id);
        return message;
    }

    @Test void publicChatPassesThroughWithoutMembershipReads() {
        var message = event();
        chat.onChat(message);
        verify(message, never()).setCanceled(true);
        verifyNoInteractions(firms);
    }

    @Test void outageAndRevocationNeverPublishSelectedMessages() {
        var first = event();
        var firm = mock(Firm.class);
        when(firm.getFirmId()).thenReturn(9);
        when(firms.listOwnedOrMemberFirms(id)).thenReturn(List.of(firm));
        when(firms.getFirmById(9)).thenThrow(new IllegalStateException("offline")).thenReturn(null);
        assertTrue(chat.enterChat(player, 9).isPresent());
        chat.membershipChanged(9);
        chat.onChat(first);
        verify(first).setCanceled(true);
        verify(firms, never()).getFirmById(9);
        reads.remove().run();
        deliveries.remove().run();
        var second = event();
        chat.onChat(second);
        verify(second).setCanceled(true);
        reads.remove().run();
        deliveries.remove().run();
        verify(player, times(2)).sendSystemMessage(any(Component.class));
        assertTrue(chat.activeFirm(id).isEmpty());
    }

    @Test void removedEmployeeIsRecheckedBeforeDelivery() {
        var message = event();
        var firm = mock(Firm.class);
        when(firm.getFirmId()).thenReturn(9);
        when(firm.getProprietorUuid()).thenReturn(UUID.randomUUID().toString());
        when(firms.listOwnedOrMemberFirms(id)).thenReturn(List.of(firm));
        when(firms.getFirmById(9)).thenReturn(firm);
        chat.enterChat(player, 9);
        chat.onChat(message);
        verify(message).setCanceled(true);
        reads.remove().run();
        verify(roster).currentEmployeeIds(9, List.of(id.toString()));
        deliveries.remove().run();
        assertTrue(chat.activeFirm(id).isEmpty());
    }

    @Test void leavingAndRejoiningInvalidatesPendingDelivery() {
        var message = event();
        var firm = mock(Firm.class);
        when(firm.getFirmId()).thenReturn(9);
        when(firm.getProprietorUuid()).thenReturn(id.toString());
        when(firms.listOwnedOrMemberFirms(id)).thenReturn(List.of(firm));
        when(firms.getFirmById(9)).thenReturn(firm);
        chat.enterChat(player, 9);
        chat.onChat(message);
        reads.remove().run();
        verifyNoInteractions(roster);
        chat.leaveChat(player);
        chat.enterChat(player, 9);
        deliveries.remove().run();
        verify(player, never()).sendSystemMessage(any(Component.class));
    }

    @Test void saturationDoesNotRunSqlInlineOrPublishToPublicChat() {
        var message = event();
        var firm = mock(Firm.class);
        when(firm.getFirmId()).thenReturn(9);
        when(firms.listOwnedOrMemberFirms(id)).thenReturn(List.of(firm));
        chat.enterChat(player, 9);
        doThrow(new RejectedExecutionException()).when(worker).execute(any());
        chat.onChat(message);
        verify(message).setCanceled(true);
        verify(firms, never()).getFirmById(9);
        verify(player).sendSystemMessage(any(Component.class));
    }
}
