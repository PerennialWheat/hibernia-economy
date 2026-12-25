package io.paradaux.treasury.elements;

import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class ElementsAccountRoutingTest {
    private final AccountService accounts = mock(AccountService.class);
    private final LedgerService ledger = mock(LedgerService.class);
    private final UUID owner = UUID.randomUUID();

    private int resolve(boolean write) {
        return ElementsCurrencyBackend.resolvePlayer(accounts, ledger, owner, write);
    }

    @Test
    void redirectWinsAndNeverCreatesAPersonalWallet() {
        Account target = mock(Account.class);
        when(accounts.findRedirectedAccount(owner)).thenReturn(Optional.of(12));
        when(accounts.getAccountById(12)).thenReturn(target);
        when(target.getAccountType()).thenReturn(AccountType.GOVERNMENT);
        assertEquals(12, resolve(false));
        assertEquals(12, resolve(true));
        verify(accounts, never()).hasGovernmentNameCollision(owner);
        verifyNoInteractions(ledger);
    }

    @Test
    void missingArchivedAndWrongTypeRedirectsFailClosed() {
        when(accounts.findRedirectedAccount(owner)).thenReturn(Optional.of(12));
        assertEquals(-1, resolve(true));
        Account target = mock(Account.class);
        when(accounts.getAccountById(12)).thenReturn(target);
        when(target.getAccountType()).thenReturn(AccountType.BUSINESS, AccountType.GOVERNMENT);
        assertEquals(-1, resolve(true));
        when(target.isArchived()).thenReturn(true);
        assertEquals(-1, resolve(false));
        assertEquals(-1, resolve(true));
        verifyNoInteractions(ledger);
    }

    @Test
    void collisionRefusesEvenAnExistingPersonalWallet() {
        when(accounts.hasGovernmentNameCollision(owner)).thenReturn(true);
        assertEquals(-1, resolve(false));
        assertEquals(-1, resolve(true));
        verify(accounts, never()).findPersonalAccountId(owner);
        verifyNoInteractions(ledger);
    }

    @Test
    void onlyWritesUseTheLedgersIdempotentStartingBalancePath() {
        when(accounts.findPersonalAccountId(owner)).thenReturn(null);
        assertEquals(-1, resolve(false));
        verifyNoInteractions(ledger);
        Account personal = mock(Account.class);
        when(personal.getAccountId()).thenReturn(8);
        when(ledger.resolveOrCreatePersonal(owner)).thenReturn(personal);
        assertEquals(8, resolve(true));
        verify(ledger).resolveOrCreatePersonal(owner);
        verify(accounts, never()).getOrCreatePersonalAccountId(owner);
    }
}
