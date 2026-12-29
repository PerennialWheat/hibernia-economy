package io.paradaux.treasury.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.commands.resolvers.PayTarget;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import java.math.BigDecimal;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PayCommandTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    /** A name that exists as both a player alt and a GOVERNMENT account on DC. */
    private static final String COLLIDING_NAME = "DCGovernmentOR";

    @Mock
    AccountService accountService;

    @Mock
    LedgerService ledgerService;

    @Mock
    PlayerDirectoryService playerDirectory;

    @Mock
    Message message;

    @Mock
    ServerPlayer sender;

    @Mock
    ServerPlayer targetPlayer;

    @Mock
    org.mockito.MockedStatic<ServerLifecycleHooks> lifecycle;

    private PayCommand command;

    @BeforeEach
    void setUp() {
        command = new PayCommand(accountService, ledgerService, playerDirectory, message);
        org.mockito.Mockito.lenient().when(sender.getGameProfile())
                .thenReturn(new com.mojang.authlib.GameProfile(UUID.randomUUID(), "Alice"));
    }

    private void online(String name, UUID id) {
        var server = org.mockito.Mockito.mock(MinecraftServer.class);
        var list = org.mockito.Mockito.mock(PlayerList.class);
        lifecycle.when(ServerLifecycleHooks::getCurrentServer).thenReturn(server);
        when(server.getPlayerList()).thenReturn(list);
        when(list.getPlayerByName(name)).thenReturn(targetPlayer);
        when(targetPlayer.getUUID()).thenReturn(id);
        when(targetPlayer.getGameProfile()).thenReturn(new com.mojang.authlib.GameProfile(id, name));
    }

    @Test
    void pay_refusesAndPromptsWhenNameIsBothPlayerAndGovernment() {
        // The name resolves to a cached player AND a non-archived gov account.
        online(COLLIDING_NAME, UUID.randomUUID());
        when(accountService.governmentAccountExists(COLLIDING_NAME)).thenReturn(true);

        command.pay(sender, new PayTarget(COLLIDING_NAME), new BigDecimal("100"));

        // It must refuse (deterministically) and tell the sender to disambiguate —
        // never silently move money to either account.
        verify(message).send(sender, "treasury.pay.ambiguous", "target", COLLIDING_NAME);
        verify(ledgerService, never()).transfer(any());
    }

    @Test
    void pay_refusesDirectoryOnlyPlayerWithGovernmentNameBeforeOpeningAWallet() {
        when(playerDirectory.resolveUuidByName(COLLIDING_NAME)).thenReturn(java.util.Optional.of(UUID.randomUUID()));
        when(accountService.governmentAccountExists(COLLIDING_NAME)).thenReturn(true);

        command.pay(sender, new PayTarget(COLLIDING_NAME), new BigDecimal("100"));

        verify(message).send(sender, "treasury.pay.ambiguous", "target", COLLIDING_NAME);
        verify(accountService, never()).getOrCreatePersonalAccountId(any());
        org.mockito.Mockito.verifyNoInteractions(ledgerService);
    }

    @Test
    void pay_paysGovernmentWhenNameIsGovOnly_uncachedPlayer() {
        // No cached player for the name → falls through to the gov account.

        var gov = io.paradaux.treasury.model.economy.Account.builder()
                .accountId(49929)
                .displayName(COLLIDING_NAME)
                .isArchived(false)
                .build();
        when(accountService.getGovernmentAccountByName(COLLIDING_NAME)).thenReturn(gov);
        when(accountService.getOrCreatePersonalAccountId(any())).thenReturn(7);
        when(accountService.getBalanceReadOnly(7)).thenReturn(new BigDecimal("1000"));
        when(sender.getUUID()).thenReturn(java.util.UUID.randomUUID());

        command.pay(sender, new PayTarget(COLLIDING_NAME), new BigDecimal("100"));

        // governmentAccountExists isn't consulted (no cached player), and the
        // payment goes to the gov account — no ambiguity prompt.
        verify(message, never()).send(sender, "treasury.pay.ambiguous", "target", COLLIDING_NAME);
        verify(ledgerService).transfer(any());
    }

    @Test
    void pay_resolvesUncachedPlayerThroughDirectory_andPaysPersonalAccount() {
        // Real player, but not in the usercache (Bedrock / never-joined-this-node):
        // the live cache misses, so resolution must fall back to the player
        // directory rather than rejecting a legitimate payee as "unknown player".
        UUID senderUuid = UUID.randomUUID();
        UUID targetUuid = UUID.randomUUID();
        when(playerDirectory.resolveUuidByName("Notch")).thenReturn(java.util.Optional.of(targetUuid));
        when(playerDirectory.resolveNameByUuid(targetUuid)).thenReturn(java.util.Optional.of("Notch"));
        when(accountService.governmentAccountExists("Notch")).thenReturn(false);
        when(sender.getUUID()).thenReturn(senderUuid);
        when(accountService.getOrCreatePersonalAccountId(senderUuid)).thenReturn(7);
        when(accountService.getBalanceReadOnly(7)).thenReturn(new BigDecimal("1000"));
        when(accountService.getOrCreatePersonalAccountId(targetUuid)).thenReturn(8);

        command.pay(sender, new PayTarget("Notch"), new BigDecimal("100"));

        ArgumentCaptor<TransferRequest> req = ArgumentCaptor.forClass(TransferRequest.class);
        verify(ledgerService).transfer(req.capture());
        assertThat(req.getValue().fromAccountId()).isEqualTo(7);
        assertThat(req.getValue().toAccountId()).isEqualTo(8);
        verify(message, never()).send(sender, "treasury.general.unknown-player");
    }

    @Test
    void pay_tagsPlayerPaymentWithPluginSystem() {
        UUID senderUuid = UUID.randomUUID();
        UUID targetUuid = UUID.randomUUID();
        online("Bob", targetUuid);
        when(accountService.governmentAccountExists("Bob")).thenReturn(false);
        when(sender.getUUID()).thenReturn(senderUuid);
        when(accountService.getOrCreatePersonalAccountId(senderUuid)).thenReturn(7);
        when(accountService.getBalanceReadOnly(7)).thenReturn(new BigDecimal("1000"));
        when(accountService.getOrCreatePersonalAccountId(targetUuid)).thenReturn(8);

        command.pay(sender, new PayTarget("Bob"), new BigDecimal("100"));

        // The /pay transfer must carry a non-null source tag so peer payments are
        // attributable instead of dumping into the "(none)" bucket (PAR-145).
        ArgumentCaptor<TransferRequest> req = ArgumentCaptor.forClass(TransferRequest.class);
        verify(ledgerService).transfer(req.capture());
        assertThat(req.getValue().pluginSystem()).isEqualTo("Treasury-Pay");
        assertThat(req.getValue().fromAccountId()).isEqualTo(7);
        assertThat(req.getValue().toAccountId()).isEqualTo(8);
    }

    @Test
    void payMemo_rejectsAMemoThatWouldOverflowTheLedgerMessageColumn() {
        var gov = io.paradaux.treasury.model.economy.Account.builder()
                .accountId(49929)
                .displayName(COLLIDING_NAME)
                .isArchived(false)
                .build();
        when(accountService.getGovernmentAccountByName(COLLIDING_NAME)).thenReturn(gov);
        when(accountService.getOrCreatePersonalAccountId(any())).thenReturn(7);
        when(sender.getUUID()).thenReturn(UUID.randomUUID());

        command.payMemo(sender, new PayTarget(COLLIDING_NAME), new BigDecimal("100"), "x".repeat(300));

        verify(message).send(sender, "treasury.pay.memo-too-long");
        verify(ledgerService, never()).transfer(any());
    }
}
