package io.paradaux.treasury.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.model.Page;
import io.paradaux.treasury.model.economy.BalanceEntry;
import io.paradaux.treasury.services.AccountService;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** {@code /baltop online} (PAR-658). */
@ExtendWith(MockitoExtension.class)
class BaltopCommandTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    @Mock
    AccountService accountService;

    @Mock
    Message message;

    @Mock
    HiberniaScheduler scheduler;

    @Mock
    net.minecraft.server.players.PlayerList roster;
    private BaltopCommand cmd;

    @BeforeEach
    void setUp() {
        cmd = new BaltopCommand(scheduler, accountService, null, message);
    }

    private CommandSourceStack source() {
        CommandSourceStack source = mock(CommandSourceStack.class);
        var server = mock(net.minecraft.server.MinecraftServer.class);
        when(source.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(roster);
        return source;
    }

    @Test
    void playersHiddenFromTheViewerAreLeftOffAndOnlineNamesAreShown() {
        ServerPlayer viewer = player("Viewer");
        ServerPlayer shown = player("Shown");
        ServerPlayer vanished = player("Vanished");
        var source = source();
        when(source.getEntity()).thenReturn(viewer);
        when(shown.broadcastToPlayer(viewer)).thenReturn(true);
        when(vanished.broadcastToPlayer(viewer)).thenReturn(true);
        when(vanished.isInvisibleTo(viewer)).thenReturn(true);
        when(roster.getPlayers()).thenReturn(List.of(viewer, shown, vanished));
        BalanceEntry entry = new BalanceEntry(7, shown.getUUID(), "stale-name", new BigDecimal("12.50"));
        when(accountService.getTopBalancesAmong(any(), eq(0), eq(10)))
                .thenReturn(new Page<>(List.of(entry), 11, 0, 10));
        when(accountService.formatAmount(new BigDecimal("12.50"))).thenReturn("$12.50");

        cmd.baltopOnline(source);
        // The roster is read before the lookup is handed off the main thread.
        verify(accountService, never()).getTopBalancesAmong(any(), anyInt(), anyInt());
        runAsyncTask();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<UUID>> owners = ArgumentCaptor.forClass(Collection.class);
        verify(accountService).getTopBalancesAmong(owners.capture(), eq(0), eq(10));
        assertThat(owners.getValue()).containsExactlyInAnyOrder(viewer.getUUID(), shown.getUUID());
        var order = inOrder(message);
        order.verify(message).send(source, "treasury.baltop.online.header", "page", "1", "pages", "2");
        order.verify(message)
                .send(source, "treasury.baltop.entry", "rank", "1", "player", "Shown", "balance", "$12.50");
        order.verify(message).send(source, "treasury.baltop.online.footer", "next", "2");
    }

    @Test
    void theConsoleSeesEveryOnlinePlayerAndRanksContinueOnLaterPages() {
        var console = source();
        ServerPlayer first = player("First");
        ServerPlayer second = player("Second");
        when(roster.getPlayers()).thenReturn(List.of(first, second));
        BalanceEntry entry = new BalanceEntry(3, second.getUUID(), "Second", new BigDecimal("1.00"));
        when(accountService.getTopBalancesAmong(any(), eq(10), eq(10)))
                .thenReturn(new Page<>(List.of(entry), 11, 10, 10));
        when(accountService.formatAmount(new BigDecimal("1.00"))).thenReturn("$1.00");

        cmd.baltopOnlinePage(console, 2);
        runAsyncTask();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<UUID>> owners = ArgumentCaptor.forClass(Collection.class);
        verify(accountService).getTopBalancesAmong(owners.capture(), eq(10), eq(10));
        assertThat(owners.getValue()).containsExactlyInAnyOrder(first.getUUID(), second.getUUID());
        verify(message).send(console, "treasury.baltop.entry", "rank", "11", "player", "Second", "balance", "$1.00");
        verify(message, never()).send(eq(console), eq("treasury.baltop.online.footer"), any(), any());
    }

    @Test
    void anEmptyPageAndAnOverflowingPageSayNobodyIsListed() {
        var console = source();
        when(roster.getPlayers()).thenReturn(List.of());
        when(accountService.getTopBalancesAmong(any(), eq(0), eq(10))).thenReturn(new Page<>(List.of(), 0, 0, 10));

        cmd.baltopOnlinePage(console, -3);
        runAsyncTask();
        cmd.baltopOnlinePage(console, Integer.MAX_VALUE);
        runAsyncTask();

        verify(message, org.mockito.Mockito.times(2)).send(console, "treasury.baltop.online.empty");
        verify(accountService).getTopBalancesAmong(any(), eq(0), eq(10));
    }

    private ServerPlayer player(String name) {
        // Lenient: a player hidden from the viewer is skipped before either is read.
        ServerPlayer player = mock(ServerPlayer.class);
        lenient().when(player.getUUID()).thenReturn(UUID.randomUUID());
        lenient().when(player.getGameProfile()).thenReturn(new com.mojang.authlib.GameProfile(UUID.randomUUID(), name));
        return player;
    }

    private void runAsyncTask() {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, org.mockito.Mockito.atLeastOnce()).runAsync(task.capture());
        task.getValue().run();
        org.mockito.Mockito.clearInvocations(scheduler);
    }
}
