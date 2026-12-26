package io.paradaux.treasury.elements;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class RegistryWriterTest {
    @Test
    void previewCompletesOnlyAtDispatchAndPreservesUnlimitedAndFailure(@TempDir Path directory) throws Exception {
        var ready = new CountDownLatch(1);
        try (var writer = new MarketWriter(null, directory)) {
            var unlimited = writer.submitAsync(() -> null).toCompletableFuture();
            var failed = writer.submitAsync(() -> {
                throw new IllegalStateException("offline");
            }).toCompletableFuture();
            writer.submit(() -> {
                ready.countDown();
                return true;
            }, (ignored, error) -> {});
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(unlimited.isDone()).isFalse();
            writer.dispatch();
            assertThat(unlimited).isCompletedWithValue(null);
            assertThat(failed).isCompletedExceptionally();
        }
    }

    @Test
    void ordersUpdatesAndReportsFailuresBackOnTheCaller(@TempDir Path directory) throws Exception {
        var work = new ArrayList<Integer>();
        var replies = new ArrayList<String>();
        var finished = new CountDownLatch(1);
        var caller = Thread.currentThread();
        try (var writer = new MarketWriter(null, directory)) {
            writer.submit(() -> {
                work.add(1);
                return Thread.currentThread();
            }, (thread, failure) -> {
                assertThat(thread).isNotSameAs(caller);
                assertThat(Thread.currentThread()).isSameAs(caller);
                replies.add("first");
            });
            writer.submit(() -> {
                work.add(2);
                throw new IllegalStateException("offline");
            }, (ignored, failure) -> replies.add(failure.getMessage()));
            writer.submit(() -> {
                work.add(3);
                finished.countDown();
                return "last";
            }, (result, failure) -> replies.add(result));
            assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(replies).isEmpty();
        }
        assertThat(work).containsExactly(1, 2, 3);
        assertThat(replies).containsExactly("first", "offline", "last");
    }
}
