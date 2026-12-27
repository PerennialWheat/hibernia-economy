package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.Account;
import com.tac5studios.elementsvault.Cause;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ElementsWalletTest {
    private final TreasuryApi api = mock(TreasuryApi.class);
    private final LedgerService ledger = mock(LedgerService.class);
    private final AccountService accounts = mock(AccountService.class);
    private final TaxApi tax = mock(TaxApi.class);
    private final ElementsCurrency currency = new ElementsCurrency(api, "$0.00");
    private final ElementsCurrencyBackend backend = new ElementsCurrencyBackend(api, accounts, ledger, tax, null, currency);
    private final UUID from = UUID.randomUUID();
    private final UUID to = UUID.randomUUID();

    @Test
    void walletAliasesAndShopIdentitiesCannotReadOrDebitTheLedger() {
        var cause = Cause.player(from, "test");
        for (String alias : java.util.List.of("#a", "account:10")) {
            Account account = new Account(from, alias, currency);
            assertFalse(backend.hasAccount(account));
            assertEquals(BigInteger.ZERO, backend.balance(account));
            assertFalse(backend.withdraw(account, BigInteger.ONE, cause).success());
            assertFalse(backend.deposit(account, BigInteger.ONE, cause).success());
        }
        for (UUID id : java.util.List.of(ElementsIds.toAccountUuid(10), ElementsIds.CHESTSHOP_SYSTEM_UUID)) {
            assertEquals(BigInteger.ZERO, backend.balance(id));
            assertFalse(backend.withdraw(id, BigInteger.ONE, Cause.plugin("test")).success());
            assertFalse(backend.transferAtomic(from, id, BigInteger.ONE, cause).orElseThrow().success());
        }
        assertFalse(backend.withdraw(to, BigInteger.ONE, cause).success());
        verifyNoInteractions(api, ledger, accounts, tax);
    }

    @Test
    void sourceAndActorSurviveLongReasonsAndKeysAreDistinct() {
        personal(to, 6);
        var wallet = spy(backend);
        doReturn(1).when(wallet).systemAccountId();
        when(api.getBalanceByAccountId(6)).thenReturn(BigDecimal.ZERO);
        var cause = Cause.shop("shop-42", from).withReason("collect\n" + "x".repeat(400));
        for (int i = 0; i < 2; i++) assertTrue(wallet.deposit(to, BigInteger.ONE, cause).success());
        var requests = org.mockito.ArgumentCaptor.forClass(TransferRequest.class);
        verify(api, times(2)).transfer(requests.capture());
        var first = requests.getAllValues().getFirst();
        assertEquals(255, first.message().length());
        assertTrue(first.message().contains(from.toString()));
        assertTrue(first.message().contains("SHOP shop-42 collect"));
        assertFalse(first.message().contains("\n"));
        assertEquals(32, first.dedupKey().length);
        assertFalse(java.util.Arrays.equals(first.dedupKey(), requests.getValue().dedupKey()));
    }

    private void personal(UUID player, int id) {
        var wallet = mock(io.paradaux.treasury.model.economy.Account.class);
        when(wallet.getAccountId()).thenReturn(id);
        when(ledger.resolveOrCreatePersonal(player)).thenReturn(wallet);
    }

    @Test
    void oneLedgerCallAndDefinitiveFailureWithoutRefund() {
        personal(from, 5);
        personal(to, 6);
        when(api.getBalanceByAccountId(5)).thenReturn(BigDecimal.TEN);
        when(api.transfer(any(TransferRequest.class))).thenReturn(42L).thenThrow(new IllegalStateException("declined"));
        var cause = Cause.player(from, "pay");
        assertTrue(backend.transferAtomic(from, to, BigInteger.TEN, cause).orElseThrow().success());
        assertFalse(backend.transferAtomic(from, to, BigInteger.TEN, cause).orElseThrow().success());
        verify(api, times(2)).transfer(any(TransferRequest.class));
        verifyNoInteractions(tax);
    }

    @Test
    void committedPaymentIsNotReportedAsFailedWhenBalanceRefreshFails() {
        personal(to, 6);
        var wallet = spy(backend);
        doReturn(1).when(wallet).systemAccountId();
        when(api.getBalanceByAccountId(6)).thenReturn(BigDecimal.ZERO).thenThrow(new IllegalStateException("read failed"));
        assertTrue(wallet.deposit(to, BigInteger.ONE, Cause.system("refund")).success());
        verify(api).transfer(any(TransferRequest.class));
    }

    @Test
    void onlyPluginIncomeToAPersonalAccountIsTaxed() {
        personal(to, 6);
        var receiver = mock(io.paradaux.treasury.model.economy.Account.class);
        when(receiver.getAccountType()).thenReturn(io.paradaux.treasury.model.economy.AccountType.PERSONAL);
        when(api.getAccountById(6)).thenReturn(receiver);
        var wallet = spy(backend);
        doReturn(1).when(wallet).systemAccountId();
        assertTrue(wallet.deposit(to, BigInteger.TEN, Cause.system("refund")).success());
        verifyNoInteractions(tax);
        assertTrue(wallet.deposit(to, BigInteger.TEN, Cause.plugin("jobs")).success());
        verify(tax).applySourceIncomeTax(to, new BigDecimal("0.10"), "jobs");
        when(receiver.getAccountType()).thenReturn(io.paradaux.treasury.model.economy.AccountType.GOVERNMENT);
        when(accounts.findRedirectedAccount(to)).thenReturn(java.util.Optional.of(6));
        when(accounts.getAccountById(6)).thenReturn(receiver);
        assertTrue(wallet.deposit(to, BigInteger.TEN, Cause.plugin("jobs")).success());
        verifyNoMoreInteractions(tax);
    }

    @Test
    void sameLedgerAccountIsNotATransfer() {
        personal(from, 5);
        personal(to, 5);
        assertFalse(backend.transferAtomic(from, to, BigInteger.ONE, Cause.player(from, "pay")).orElseThrow().success());
        verifyNoInteractions(api);
    }
}
