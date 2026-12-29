package io.paradaux.business.threading;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import io.paradaux.business.mappers.FirmPlayerMapper;
import io.paradaux.business.services.impl.FirmPlayerServiceImpl;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class MainThreadAccessTest implements io.paradaux.hibernia.testsupport.MinecraftTest {
    private final HiberniaScheduler scheduler = mock(HiberniaScheduler.class);
    private final BlockingQueue<Runnable> queue = new ArrayBlockingQueue<>(1);
    private final MainThreadAccess access = new MainThreadAccess(scheduler);

    @org.junit.jupiter.api.BeforeEach
    void queueReads() {
        doAnswer(call -> queue.add(call.getArgument(0))).when(scheduler).runSync(any());
    }

    private PlayerList server(org.mockito.MockedStatic<ServerLifecycleHooks> hooks) {
        var server = mock(MinecraftServer.class);
        var players = mock(PlayerList.class);
        hooks.when(ServerLifecycleHooks::getCurrentServer).thenReturn(server);
        when(server.getPlayerList()).thenReturn(players);
        return players;
    }

    @Test
    void workerLookupRunsOnServerThreadAndReturnsOnlineState() throws Exception {
        UUID uuid = UUID.randomUUID();
        ServerPlayer player = mock(ServerPlayer.class);
        var service = new FirmPlayerServiceImpl(mock(FirmPlayerMapper.class), access);
        try (var hooks = mockStatic(ServerLifecycleHooks.class);
                var worker = Executors.newSingleThreadExecutor()) {
            var players = server(hooks);
            when(players.getPlayer(uuid)).thenReturn(player);
            var result = worker.submit(() -> service.isOnline(uuid));

            var scheduled = queue.poll(2, TimeUnit.SECONDS);
            assertThat(scheduled).isNotNull();
            assertThat(result.isDone()).isFalse();
            scheduled.run();
            assertThat(result.get(2, TimeUnit.SECONDS)).isTrue();
            verify(players).getPlayer(uuid);
        }
    }

    @Test
    void rosterQueriesStayOnWorkerWhileOnlineFilteringIncludesProprietorOnServer() throws Exception {
        var firms = mock(io.paradaux.business.services.FirmService.class);
        var roles = mock(io.paradaux.business.mappers.FirmRoleMapper.class);
        var staff = mock(io.paradaux.business.mappers.FirmStaffMapper.class);
        UUID owner = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        var firm = new io.paradaux.business.internal.model.Firm();
        firm.setFirmId(7);
        firm.setProprietorUuid(owner.toString());
        when(firms.getAnyFirmById(7)).thenReturn(firm);
        Thread serverThread = Thread.currentThread();
        when(staff.listCurrentEmployeesByFirm(7)).thenAnswer(call -> {
            assertThat(Thread.currentThread()).isNotSameAs(serverThread);
            var employee = new io.paradaux.business.internal.model.FirmEmployee();
            employee.setPlayerUuid(offline.toString());
            return new java.util.ArrayList<>(java.util.List.of(employee));
        });
        var service = new io.paradaux.business.services.impl.FirmStaffServiceImpl(
                firms, roles, staff, null, () -> null, access);
        ServerPlayer ownerPlayer = mock(ServerPlayer.class);
        try (var hooks = mockStatic(ServerLifecycleHooks.class);
                var worker = Executors.newSingleThreadExecutor()) {
            var players = server(hooks);
            when(players.getPlayer(owner)).thenReturn(ownerPlayer);
            var result = worker.submit(() -> service.getOnlineEmployees(7));

            var scheduled = queue.poll(2, TimeUnit.SECONDS);
            assertThat(scheduled).isNotNull();
            scheduled.run();
            assertThat(result.get(2, TimeUnit.SECONDS)).containsExactly(ownerPlayer);
            verify(players).getPlayer(owner);
            verify(players).getPlayer(offline);
        }
    }

    @Test
    void serverThreadReadsInlineWithoutScheduling() {
        when(scheduler.isMainThread()).thenReturn(true);
        assertThat(access.read(() -> "value")).isEqualTo("value");
        verify(scheduler, never()).runSync(any());
    }

    @Test
    void interruptedWaitRestoresInterruptAndCancelsRead() {
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> access.read(() -> fail("late read")))
                    .isInstanceOf(IllegalStateException.class).hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verifyAbandonedRead();
    }

    @Test
    void stalledServerCancelsReadInsteadOfLeavingWorkerBlocked() {
        assertThatThrownBy(() -> access.read(() -> fail("late read")))
                .isInstanceOf(IllegalStateException.class).hasCauseInstanceOf(TimeoutException.class);
        verifyAbandonedRead();
    }

    private void verifyAbandonedRead() {
        var task = queue.remove();
        task.run();
        assertThat(((Future<?>) task).isCancelled()).isTrue();
    }
}
