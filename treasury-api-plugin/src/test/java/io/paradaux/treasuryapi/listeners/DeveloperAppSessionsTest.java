package io.paradaux.treasuryapi.listeners;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import net.minecraft.server.MinecraftServer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasuryapi.TreasuryAPI;
import io.paradaux.treasuryapi.model.apps.PendingGrant;
import io.paradaux.treasuryapi.model.apps.WaitingGrant;
import io.paradaux.treasuryapi.services.DeveloperGrantService;
import io.paradaux.treasuryapi.services.PendingGrantCache;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DeveloperAppSessionsTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    private final UUID uuid = UUID.randomUUID();
    private final TreasuryAPI plugin = mock(TreasuryAPI.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
    private final DeveloperGrantService grants = mock(DeveloperGrantService.class);
    private final PendingGrantCache cache = new PendingGrantCache();
    private final Message message = mock(Message.class);
    private final ServerPlayer player = mock(ServerPlayer.class);
    private final MinecraftServer server = mock(MinecraftServer.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
    private final HiberniaScheduler scheduler = mock(HiberniaScheduler.class);
    private DeveloperAppSessions sessions;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.doAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            return null;
        }).when(scheduler).runSync(any());
        when(server.getPlayerList().getPlayer(uuid)).thenReturn(player);
        when(player.getServer()).thenReturn(server);
        when(player.getUUID()).thenReturn(uuid);
        sessions = new DeveloperAppSessions(plugin, grants, cache, message, scheduler);
    }

    private void join() {
        sessions.join(player);
    }

    private static PendingGrant pending(String id) {
        PendingGrant grant = new PendingGrant();
        grant.setPublicId(id);
        return grant;
    }

    private WaitingGrant waiting(UUID approver, String id) {
        WaitingGrant grant = new WaitingGrant();
        grant.setApproverUuid(approver);
        grant.setPublicId(id);
        return grant;
    }

    @Test
    void remindsOncePerGrantPerSession() {
        when(grants.available(uuid)).thenReturn(true);
        when(grants.pending(uuid)).thenReturn(List.of(pending("a"), pending("b")));
        when(grants.availableAmong(anySet())).thenReturn(Set.of(uuid));
        when(grants.waiting())
                .thenReturn(List.of(waiting(uuid, "a"), waiting(uuid, "b"), waiting(UUID.randomUUID(), "z")));

        join();
        sessions.welcome(uuid);
        sessions.poll();

        verify(message, times(1)).send(player, "treasuryapi.apps.reminder");
        assertThat(cache.get(uuid)).containsExactly("a", "b");

        when(grants.waiting()).thenReturn(List.of(waiting(uuid, "c")));
        sessions.poll();
        verify(message, times(2)).send(player, "treasuryapi.apps.reminder");

        sessions.quit(uuid);
        assertThat(cache.get(uuid)).isEmpty();
        join();
        sessions.poll();
        verify(message, times(3)).send(player, "treasuryapi.apps.reminder");
    }

    @Test
    void showsTheCommandOnlyWhileTheFeatureIsOpen() {
        when(grants.availableAmong(anySet())).thenReturn(Set.of(uuid));
        join();
        sessions.poll();
        sessions.poll();
        assertThat(sessions.visible(uuid)).isTrue();
        verify(server.getCommands(), times(1)).sendCommands(player);

        when(grants.availableAmong(anySet())).thenReturn(Set.of());
        sessions.poll();
        assertThat(sessions.visible(uuid)).isFalse();
        verify(server.getCommands(), times(2)).sendCommands(player);
    }

    @Test
    void readsNoGrantsForAPlayerItIsClosedTo() {
        when(grants.availableAmong(anySet())).thenReturn(Set.of());
        join();
        sessions.welcome(uuid);
        sessions.poll();

        verify(grants, never()).pending(uuid);
        verify(grants, never()).waiting();
        assertThat(sessions.visible(uuid)).isFalse();
        verify(message, never()).send(player, "treasuryapi.apps.reminder");
    }

    @Test
    void joiningQueriesOffTheServerThread() {
        join();

        verify(grants, never()).available(uuid);
        verify(scheduler).runLater(org.mockito.ArgumentMatchers.eq(40L), any());
    }
}
