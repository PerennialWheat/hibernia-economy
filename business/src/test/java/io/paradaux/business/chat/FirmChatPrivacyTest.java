package io.paradaux.business.chat;

import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.services.FirmService;
import io.paradaux.business.services.FirmStaffService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.ServerChatEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FirmChatPrivacyTest {
    @org.junit.jupiter.api.BeforeAll
    static void bootstrapMinecraft() {
        try (var mods = org.mockito.Mockito.mockStatic(net.neoforged.fml.loading.LoadingModList.class)) {
            var empty = org.mockito.Mockito.mock(net.neoforged.fml.loading.LoadingModList.class);
            mods.when(net.neoforged.fml.loading.LoadingModList::get).thenReturn(empty);
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        }
    }

    private final UUID id = UUID.randomUUID();
    private final ServerPlayer player = mock(ServerPlayer.class);
    private final FirmService firms = mock(FirmService.class);
    private final FirmChatServiceImpl chat = new FirmChatServiceImpl(firms, mock(FirmStaffService.class),
            Logger.getAnonymousLogger(), () -> 42L, ignored -> false, null);

    private ServerChatEvent event() {
        var message = mock(ServerChatEvent.class);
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
        verify(first, never()).getMessage();
        var second = event();
        chat.onChat(second);
        verify(second).setCanceled(true);
        verify(second, never()).getMessage();
        verify(player, times(2)).sendSystemMessage(any(Component.class));
        assertTrue(chat.activeFirm(id).isEmpty());
    }
}
