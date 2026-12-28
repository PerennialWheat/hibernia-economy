package io.paradaux.treasury.commands;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.commands.resolvers.PlayerName;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BalanceCommandTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    @Mock
    AccountService accountService;

    @Mock
    PlayerDirectoryService playerDirectory;

    @Mock
    Message message;

    @Mock
    CommandSourceStack sender;

    private BalanceCommand cmd;

    @BeforeEach
    void setUp() {
        cmd = new BalanceCommand(accountService, playerDirectory, message);
    }

    @Test
    void balanceOther_uncachedPlayer_resolvesViaDirectory() {
        UUID uuid = UUID.randomUUID();
        when(playerDirectory.resolveUuidByName("Dodrio3")).thenReturn(Optional.of(uuid));
        when(playerDirectory.resolveNameByUuid(uuid)).thenReturn(Optional.of("Dodrio3"));
        when(accountService.getBalanceByOwnerUuid(uuid)).thenReturn(new BigDecimal("42.00"));
        when(accountService.formatAmount(new BigDecimal("42.00"))).thenReturn("$42.00");

        cmd.balanceOther(sender, new PlayerName("Dodrio3"));

        // Resolved by name despite the cache miss; balance reported for the real UUID.
        verify(accountService).getBalanceByOwnerUuid(uuid);
        verify(message).send(sender, "treasury.balance.other", "player", "Dodrio3", "balance", "$42.00");
        verify(message, never()).send(sender, "treasury.general.unknown-player");
    }

    @Test
    void balanceOther_uncachedAndNotInDirectory_unknownPlayer() {
        when(playerDirectory.resolveUuidByName("ghost")).thenReturn(Optional.empty());

        cmd.balanceOther(sender, new PlayerName("ghost"));

        verify(message).send(sender, "treasury.general.unknown-player");
        verify(accountService, never()).getBalanceByOwnerUuid(any());
    }
}
