package io.paradaux.treasury.elements;

import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TradeRecoveryTest {
    @Test
    void restartQuarantinesOnlyAffectedTradesUntilReviewed(@TempDir Path dir) throws Exception {
        var mapper = mock(ChestShopMarketMapper.class);
        var trade = new TradeRecovery.Intent(UUID.randomUUID(), UUID.randomUUID(), "market", "diamond",
                true, 3, "12.00", "{id:minecraft:diamond}", "owner", "world", false);
        var original = new TradeRecovery(dir, mapper);
        original.restore();
        original.prepare(trade);
        for (boolean committed : new boolean[] {false, true}) {
            when(mapper.settlementEvidence(eq(trade.id()), any(), any())).thenReturn(committed ? 2 : 0);
            var reopened = new TradeRecovery(dir, mapper);
            reopened.restore();
            assertThatThrownBy(() -> reopened.check(trade.customer(), "elsewhere")).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> reopened.check(UUID.randomUUID(), "market")).isInstanceOf(IllegalStateException.class);
            reopened.check(UUID.randomUUID(), "elsewhere");
            assertThat(dir.resolve(trade.id() + ".json")).exists();
        }
        verify(mapper, times(2)).settlementEvidence(eq(trade.id()), any(), any());
        verifyNoMoreInteractions(mapper);
        original.delivered(trade.id());
        try (var files = Files.list(dir)) {
            assertThat(files.toList()).anyMatch(file -> file.getFileName().toString().endsWith(".jsonl"));
        }
        original.check(trade.customer(), "market");
        assertThat(dir.resolve(trade.id() + ".json")).doesNotExist();
        Files.writeString(dir.resolve("broken.json"), "{");
        var broken = new TradeRecovery(dir, mapper);
        broken.restore();
        assertThatThrownBy(() -> broken.check(UUID.randomUUID(), "elsewhere")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void releaseOnlyReadOnlyUnpaidPurchasesAndRequireExplicitReview(@TempDir Path dir) {
        var mapper = mock(ChestShopMarketMapper.class);
        var customer = UUID.randomUUID();
        var operator = UUID.randomUUID();
        var id = UUID.randomUUID();
        var trade = new TradeRecovery.Intent(id, customer, "server", "diamond",
                true, 1, "4", "diamond", "null", "world", true);
        var live = new TradeRecovery(dir, mapper);
        live.restore();
        live.prepare(trade);
        assertThat(live.review(id, "unpaid", operator)).contains("No reviewable");
        when(mapper.settlementEvidence(eq(id), any(), any())).thenReturn(2, 2, 1, 0);
        var reopened = new TradeRecovery(dir, mapper);
        reopened.restore();
        assertThat(reopened.list(1)).contains(id.toString());
        assertThat(reopened.review(id, "unpaid", operator)).contains("mismatch");
        assertThat(reopened.review(id, "inconsistent", operator)).contains("mismatch");
        assertThatThrownBy(() -> reopened.check(customer, "server")).isInstanceOf(IllegalStateException.class);
        var rolledBack = new TradeRecovery(dir, mapper);
        rolledBack.restore();
        rolledBack.check(customer, "server");
        assertThat(dir.resolve("reviewed").resolve(id + "-auto-unpaid.json")).exists();
    }

    @Test
    void manualResolutionIsAuditedAndCannotClearAChangedFile(@TempDir Path dir) throws Exception {
        var mapper = mock(ChestShopMarketMapper.class);
        var id = UUID.randomUUID();
        var operator = UUID.randomUUID();
        var trade = new TradeRecovery.Intent(id, UUID.randomUUID(), "shop", "diamond",
                false, 1, "4", "diamond", "owner", "world", false);
        var live = new TradeRecovery(dir, mapper);
        live.restore();
        live.prepare(trade);
        var next = new TradeRecovery(dir, mapper);
        next.restore();
        var path = dir.resolve(id + ".json");
        String original = Files.readString(path);
        Files.writeString(path, original.replace("diamond", "gold"));
        assertThatThrownBy(() -> next.review(id, "unpaid", operator)).isInstanceOf(java.io.UncheckedIOException.class);
        assertThatThrownBy(() -> next.check(trade.customer(), trade.shop())).isInstanceOf(IllegalStateException.class);
        Files.writeString(path, original);
        assertThat(next.review(id, "unpaid", operator)).contains("Archived");
        assertThat(next.review(id, "unpaid", operator)).contains("No reviewable");
        assertThat(dir.resolve("reviewed").resolve(id + "-unpaid-" + operator + ".json")).exists();
        next.check(trade.customer(), trade.shop());
    }

    @Test
    void onlyAnUncleanExitPreservesEvidenceWithoutReplayingItems(@TempDir Path dir) throws Exception {
        for (boolean clean : new boolean[]{false, true}) {
            Path folder = dir.resolve(String.valueOf(clean));
            var mapper = mock(ChestShopMarketMapper.class);
            var trade = new TradeRecovery.Intent(UUID.randomUUID(), UUID.randomUUID(), "shop", "diamond",
                    true, 1, "4", "diamond", "null", "world", true);
            var live = new TradeRecovery(folder, mapper);
            live.restore();
            live.prepare(trade);
            live.delivered(trade.id());
            if (clean) live.stopped();
            var next = new TradeRecovery(folder, mapper);
            next.restore();
            assertThat(next.list(1).contains("crash-review")).isEqualTo(!clean);
            assertThat(next.list(1)).contains("0 interrupted deliveries");
            try (var files = Files.walk(folder)) {
                Path evidence = files.filter(f -> f.toString().endsWith(".jsonl")).findFirst().orElseThrow();
                assertThat(Files.readString(evidence)).contains("appliedAt", trade.id().toString());
                assertThat(evidence.startsWith(folder.resolve("crash-review"))).isEqualTo(!clean);
            }
            verifyNoInteractions(mapper);
        }
    }

    @Test
    void shutdownDeclinesWaitingReservationWithoutExecutingIt(@TempDir Path dir) throws Exception {
        var writer = new MarketWriter(null, dir.resolve("sales"));
        var touched = new AtomicBoolean();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var result = writer.submitAsync(() -> {
            entered.countDown();
            return writer.reserve(() -> touched.compareAndSet(false, true));
        });
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        writer.close();
        assertThat(result.toCompletableFuture().join()).isFalse();
        assertThat(touched).isFalse();
    }

    @Test
    void aTimedOutHandoffCannotTakeInventoryOnALaterTick(@TempDir Path dir) throws Exception {
        try (var writer = new MarketWriter(null, dir.resolve("sales"))) {
            var touched = new AtomicBoolean();
            var attempt = CompletableFuture.supplyAsync(() -> writer.reserve(() -> touched.compareAndSet(false, true)));
            assertThatThrownBy(() -> attempt.get(5, TimeUnit.SECONDS)).hasRootCauseInstanceOf(java.util.concurrent.TimeoutException.class);
            writer.dispatch();
            assertThat(touched).isFalse();
        }
    }
}
