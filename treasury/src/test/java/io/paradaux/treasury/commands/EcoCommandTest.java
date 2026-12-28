package io.paradaux.treasury.commands;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.commands.resolvers.KnownPlayerLookup;
import io.paradaux.treasury.commands.resolvers.PlayerName;
import io.paradaux.treasury.internal.model.config.EconomyConfiguration;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** ADT-252: /eco accepts a player the economy knows even if the usercache does not. */
class EcoCommandTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    private AccountService accountService;
    private LedgerService ledgerService;
    private PlayerDirectoryService directory;
    private Message message;
    private CommandSourceStack sender;
    private EconomyConfiguration economyConfig;
    private EcoCommand command;

    @BeforeEach
    void setUp() {
        accountService = mock(AccountService.class);
        ledgerService = mock(LedgerService.class);
        directory = mock(PlayerDirectoryService.class);
        message = mock(Message.class);
        sender = mock(CommandSourceStack.class);
        when(sender.getTextName()).thenReturn("Admin");
        economyConfig = mock(EconomyConfiguration.class);
        command = new EcoCommand(
                accountService,
                ledgerService,
                message,
                economyConfig,
                new KnownPlayerLookup(directory),
                new io.paradaux.treasury.services.impl.AdminConfirmationServiceImpl());
    }


    @Test
    void give_playerOutsideTheUsercacheKnownToTheDirectory_isPaid() {
        UUID uuid = UUID.randomUUID();
        when(directory.resolveUuidByName("Dodrio3")).thenReturn(Optional.of(uuid));
        when(directory.resolveNameByUuid(uuid)).thenReturn(Optional.of("Dodrio3"));
        when(accountService.formatAmount(any())).thenReturn("$5.00");

        command.give(sender, new PlayerName("Dodrio3"), new BigDecimal("5.00"));

        verify(ledgerService).adminGive(eq(uuid), eq(new BigDecimal("5.00")), eq("Admin give by Admin"), any());
        verify(message, never()).send(sender, "treasury.general.unknown-player");
    }

    @Test
    void give_unknownPlayer_isRefused() {
        when(directory.resolveUuidByName("ghost")).thenReturn(Optional.empty());

        command.give(sender, new PlayerName("ghost"), new BigDecimal("5.00"));

        verify(message).send(sender, "treasury.general.unknown-player");
        verify(ledgerService, never()).adminGive(any(), any(), any(), any());
    }

    private UUID knownPlayer(String name) {
        UUID uuid = UUID.randomUUID();
        when(directory.resolveUuidByName(name)).thenReturn(Optional.of(uuid));
        when(directory.resolveNameByUuid(uuid)).thenReturn(Optional.of(name));
        when(accountService.formatAmount(any())).thenReturn("$5.00");
        return uuid;
    }

    private CommandSourceStack admin() {
        when(economyConfig.getStartingBalance()).thenReturn(new BigDecimal("10000"));
        var player = mock(net.minecraft.server.level.ServerPlayer.class);
        when(sender.getPlayer()).thenReturn(player);
        when(player.getUUID()).thenReturn(UUID.randomUUID());
        return sender;
    }

    @Test
    void set_firstRunOnlyPreviews_andConfirmApplies() {
        UUID uuid = knownPlayer("Steve");
        CommandSourceStack admin = admin();

        command.set(admin, new PlayerName("Steve"), new BigDecimal("5.00"));

        verify(ledgerService, never()).adminSet(any(), any(), any(), any());
        verify(message).send(eq(admin), eq("treasury.eco.set.confirm"), any(Object[].class));

        command.setConfirm(admin, new PlayerName("Steve"), new BigDecimal("5.00"));

        verify(ledgerService).adminSet(eq(uuid), eq(new BigDecimal("5.00")), any(), any());
    }

    @Test
    void set_confirmWithoutAPreview_doesNothing() {
        knownPlayer("Steve");
        CommandSourceStack admin = admin();

        command.setConfirm(admin, new PlayerName("Steve"), new BigDecimal("5.00"));

        verify(ledgerService, never()).adminSet(any(), any(), any(), any());
        verify(message).send(eq(admin), eq("treasury.admin.confirm.expired"), any(Object[].class));
    }

    @Test
    void set_confirmForADifferentAmount_doesNothing() {
        knownPlayer("Steve");
        CommandSourceStack admin = admin();

        command.set(admin, new PlayerName("Steve"), new BigDecimal("5.00"));
        command.setConfirm(admin, new PlayerName("Steve"), new BigDecimal("6.00"));

        verify(ledgerService, never()).adminSet(any(), any(), any(), any());
    }

    @Test
    void set_consoleCanConfirmInOneCall() {
        UUID uuid = knownPlayer("Steve");

        command.setConfirm(sender, new PlayerName("Steve"), new BigDecimal("5.00"));

        verify(ledgerService).adminSet(eq(uuid), eq(new BigDecimal("5.00")), any(), any());
    }

    @Test
    void reset_firstRunOnlyPreviews_andConfirmApplies() {
        UUID uuid = knownPlayer("Steve");
        CommandSourceStack admin = admin();

        command.reset(admin, new PlayerName("Steve"));

        verify(ledgerService, never()).adminReset(any(), any());
        verify(message).send(eq(admin), eq("treasury.eco.reset.confirm"), any(Object[].class));

        command.resetConfirm(admin, new PlayerName("Steve"));

        verify(ledgerService).adminReset(eq(uuid), any());
    }

    @Test
    void reset_confirmWithoutAPreview_doesNothing() {
        knownPlayer("Steve");

        command.resetConfirm(admin(), new PlayerName("Steve"));

        verify(ledgerService, never()).adminReset(any(), any());
    }
}
