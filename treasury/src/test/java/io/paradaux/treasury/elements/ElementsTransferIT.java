package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.Cause;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.internal.api.TreasuryApiImpl;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.testsupport.IntegrationTestBase;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ElementsTransferIT extends IntegrationTestBase {
    @Test
    void bothPostingsShareOneTransactionAndAnOverdrawLeavesBothBalancesIntact() {
        var ledger = injector.getInstance(LedgerService.class);
        var accounts = injector.getInstance(AccountService.class);
        ledger.bootstrapGovernmentAccounts();
        var api = injector.getInstance(TreasuryApiImpl.class);
        var backend = new ElementsCurrencyBackend(api, accounts, ledger, injector.getInstance(TaxApi.class),
                null, new ElementsCurrency(api, "$0.00"));
        UUID from = UUID.randomUUID();
        UUID to = UUID.randomUUID();
        int sender = ledger.resolveOrCreatePersonal(from).getAccountId();
        int receiver = ledger.resolveOrCreatePersonal(to).getAccountId();
        int faucet = accounts.getGovernmentAccountByName("starting-balances").getAccountId();
        ledger.transfer(new TransferRequest(faucet, sender, BigDecimal.TEN, "fund", from, null, "test", null));
        BigInteger before = backend.balance(from);
        BigInteger other = backend.balance(to);
        var cause = Cause.player(from, "pay");
        BigInteger amount = BigInteger.valueOf(125);
        assertThat(backend.transferAtomic(from, to, amount, cause).orElseThrow().success()).isTrue();
        long txn = ledger.getTransactionHistory(sender, 0, 1).items().getFirst().getTxnId();
        assertThat(ledger.getTransactionHistory(receiver, 0, 1).items().getFirst().getTxnId()).isEqualTo(txn);
        assertThat(backend.transferAtomic(from, to, before, cause).orElseThrow().success()).isFalse();
        assertThat(backend.balance(from)).isEqualTo(before.subtract(amount));
        assertThat(backend.balance(to)).isEqualTo(other.add(amount));
    }
}
