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
                true, 3, "12.00", "{id:minecraft:diamond}", "owner", "world");
        var original = new TradeRecovery(dir, mapper);
        original.restore();
        original.prepare(trade);
        for (boolean committed : new boolean[] {false, true}) {
            when(mapper.saleRecorded(trade.id())).thenReturn(committed);
            var reopened = new TradeRecovery(dir, mapper);
            reopened.restore();
            assertThatThrownBy(() -> reopened.check(trade.customer(), "elsewhere")).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> reopened.check(UUID.randomUUID(), "market")).isInstanceOf(IllegalStateException.class);
            reopened.check(UUID.randomUUID(), "elsewhere");
            assertThat(dir.resolve(trade.id() + ".json")).exists();
        }
        verify(mapper, times(2)).saleRecorded(trade.id());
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
