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
    void balanceCheckoutsNeverRunOnTheSubmittingThread(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var api = injector.getInstance(TreasuryApiImpl.class);
        var ledger = injector.getInstance(LedgerService.class);
        var player = UUID.randomUUID();
        ledger.bootstrapGovernmentAccounts();
        ledger.resolveOrCreatePersonal(player);
        var caller = Thread.currentThread();
        var reads = new java.util.concurrent.ConcurrentLinkedQueue<Thread>();
        var real = injector.getInstance(AccountService.class);
        var accounts = org.mockito.Mockito.mock(AccountService.class, call -> {
            reads.add(Thread.currentThread());
            return call.getMethod().invoke(real, call.getArguments());
        });
        var backend = new ElementsCurrencyBackend(api, accounts, ledger, injector.getInstance(TaxApi.class),
                null, new ElementsCurrency(api, "$0.00"));
        try (var writer = new MarketWriter(null, dir.resolve("sales"))) {
            backend.attach(writer, injector.getInstance(ShopPayments.class));
            var balance = backend.balanceAsync(player).toCompletableFuture();
            var preview = backend.previewBalance(player).orElseThrow().toCompletableFuture();
            var done = java.util.concurrent.CompletableFuture.allOf(balance, preview);
            var limit = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (!done.isDone() && System.nanoTime() < limit) {
                writer.dispatch();
                Thread.sleep(5);
            }
            assertThat(done).isCompleted();
            assertThat(balance.join()).isEqualTo(preview.join());
            assertThat(reads).isNotEmpty().doesNotContain(caller);
            assertThat(reads).extracting(Thread::getName).contains("Treasury-market", "Treasury-preview");
        }
    }

    @Test
    void asyncTransfersCompleteInOrderWithCommittedBalances(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        exerciseTransfers(dir, injector.getInstance(ShopPayments.class));
    }

    @Test
    void missingCommitReplyUsesOriginalPostingAndBalances(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var real = injector.getInstance(ShopPayments.class);
        var interrupted = org.mockito.Mockito.mock(ShopPayments.class);
        org.mockito.Mockito.when(interrupted.personalWallet(org.mockito.Mockito.any()))
                .thenAnswer(call -> real.personalWallet(call.getArgument(0)));
        org.mockito.Mockito.doAnswer(call -> {
            real.transfer(call.getArgument(0), call.getArgument(1));
            throw new IllegalStateException("Lost reply after commit");
        }).when(interrupted).transfer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
        org.mockito.Mockito.when(interrupted.committed(org.mockito.Mockito.any()))
                .thenAnswer(call -> real.committed(call.getArgument(0)));
        exerciseTransfers(dir, interrupted);
        org.mockito.Mockito.verify(interrupted).committed(org.mockito.Mockito.any());
    }

    @Test
    void repeatedEscrowKeyCannotAuthorizeASecondDelivery(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var ledger = injector.getInstance(LedgerService.class);
        var accounts = injector.getInstance(AccountService.class);
        ledger.bootstrapGovernmentAccounts();
        var api = injector.getInstance(TreasuryApiImpl.class);
        var backend = new ElementsCurrencyBackend(api, accounts, ledger, injector.getInstance(TaxApi.class),
                new io.paradaux.treasury.internal.model.config.ElementsConfiguration(), new ElementsCurrency(api, "$0.00"));
        UUID player = UUID.randomUUID();
        int sender = ledger.resolveOrCreatePersonal(player).getAccountId();
        int faucet = accounts.getGovernmentAccountByName("starting-balances").getAccountId();
        ledger.transfer(new TransferRequest(faucet, sender, BigDecimal.TEN, "fund", player, null, "test", null));
        var before = backend.balance(player);
        var key = UUID.randomUUID();
        var cause = Cause.auction("listing", player).withReason("bid " + key);
        try (var writer = new MarketWriter(null, dir.resolve("sales"))) {
            backend.attach(writer, injector.getInstance(ShopPayments.class));
            var first = backend.escrow(key, player, BigInteger.TEN, false, cause).toCompletableFuture();
            var replay = backend.escrow(key, player, BigInteger.TEN, false, cause).toCompletableFuture();
            long limit = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (!replay.isDone() && System.nanoTime() < limit) {
                writer.dispatch();
                Thread.sleep(5);
            }
            assertThat(first).isCompleted();
            assertThat(first.join().transactionId()).isPositive();
            assertThat(replay).isCompletedExceptionally();
            assertThat(backend.balance(player)).isEqualTo(before.subtract(BigInteger.TEN));
        }
    }

    private void exerciseTransfers(java.nio.file.Path dir, ShopPayments payments)
            throws Exception {
        var ledger = injector.getInstance(LedgerService.class);
        var accounts = injector.getInstance(AccountService.class);
        ledger.bootstrapGovernmentAccounts();
        var api = injector.getInstance(TreasuryApiImpl.class);
        var backend = new ElementsCurrencyBackend(api, accounts, ledger, injector.getInstance(TaxApi.class),
                null, new ElementsCurrency(api, "$0.00"));
        UUID from = UUID.randomUUID();
        UUID to = UUID.randomUUID();
        int sender = ledger.resolveOrCreatePersonal(from).getAccountId();
        ledger.resolveOrCreatePersonal(to);
        int faucet = accounts.getGovernmentAccountByName("starting-balances").getAccountId();
        ledger.transfer(new TransferRequest(faucet, sender, BigDecimal.TEN, "fund", from, null, "test", null));
        var before = backend.balance(from);
        var other = backend.balance(to);
        var cause = Cause.player(from, "pay");
        try (var writer = new MarketWriter(null, dir.resolve("sales"))) {
            backend.attach(writer, payments);
            var first = backend.transferAsync(from, to, before, cause).toCompletableFuture();
            var second = backend.transferAsync(from, to, before, cause).toCompletableFuture();
            var done = new java.util.concurrent.CountDownLatch(1);
            writer.submit(() -> { done.countDown(); return true; }, (value, error) -> {});
            assertThat(done.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(first.isDone()).isFalse();
            writer.dispatch();
            var paid = first.join();
            assertThat(paid.result().success()).isTrue();
            assertThat(paid.result().before().amount()).isEqualTo(before);
            assertThat(paid.result().after().amount()).isEqualTo(BigInteger.ZERO);
            assertThat(paid.recipientAfter().amount()).isEqualTo(other.add(before));
            assertThat(second.join().result().success()).isFalse();
            assertThat(backend.balance(to)).isEqualTo(other.add(before));
        }
    }

    @Test
    void bothPostingsShareOneTransactionAndAnOverdrawLeavesBothBalancesIntact() throws Exception {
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

        // Two competing purchases cannot spend the same remaining balance.
        BigInteger remaining = before.subtract(amount);
        var gate = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<Boolean> purchase = () -> {
            gate.await(5, java.util.concurrent.TimeUnit.SECONDS);
            return backend.transferAtomic(from, to, remaining, cause).orElseThrow().success();
        };
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = pool.submit(purchase);
            var second = pool.submit(purchase);
            assertThat(java.util.List.of(first.get(), second.get())).containsExactlyInAnyOrder(true, false);
        }
        assertThat(backend.balance(from)).isEqualTo(BigInteger.ZERO);
        assertThat(backend.balance(to)).isEqualTo(other.add(before));
    }
}
