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
    void deadlineDistinguishesUnstartedWorkFromLateCommitAndDrainsExactlyOnce(@TempDir Path dir)
            throws Exception {
        var started = new CountDownLatch(2);
        var released = new CountDownLatch(1);
        var returned = new CountDownLatch(2);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var replies = new ArrayList<Thread>();
        var server = Thread.currentThread();
        var writer = new MarketWriter(null, dir);
        java.util.function.Supplier<Integer> blocked = () -> {
            started.countDown();
            try {
                // A JDBC driver may return a commit result after ignoring interruption.
                while (released.getCount() > 0) {
                    try {
                        if (released.await(5, TimeUnit.SECONDS)) break;
                        throw new AssertionError("release timeout");
                    } catch (InterruptedException ignored) {}
                }
                return 42;
            } finally {
                returned.countDown();
            }
        };
        try {
            var transfer = writer.transfer(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                    () -> new MarketWriter.Payment<>(1, 2, blocked)).toCompletableFuture();
            var preview = writer.preview(blocked).toCompletableFuture();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            var settlement = writer.submitAsync(calls::incrementAndGet).toCompletableFuture();
            var queued = writer.preview(calls::incrementAndGet).toCompletableFuture();
            writer.submit(calls::incrementAndGet, (ignored, failure) -> replies.add(Thread.currentThread()));
            for (var future : java.util.List.of(transfer, preview, settlement, queued)) {
                future.whenComplete((value, error) -> replies.add(Thread.currentThread()));
            }
            writer.close(20, TimeUnit.MILLISECONDS);
            assertThat(transfer).isCompletedExceptionally();
            assertThat(transfer.handle((value, error) -> error).join()).isInstanceOf(MarketWriter.OutcomeUnknown.class);
            assertThat(preview).isCompletedExceptionally();
            assertThat(settlement.handle((value, error) -> error).join())
                    .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
            assertThat(queued).isCompletedExceptionally();
            assertThat(replies).containsExactly(server, server, server, server, server);
            assertThat(writer.submitAsync(calls::incrementAndGet).toCompletableFuture()).isCompletedExceptionally();
        } finally {
            released.countDown();
            writer.close();
        }
        assertThat(returned.await(5, TimeUnit.SECONDS)).isTrue();
        writer.dispatch();
        assertThat(calls.get()).isZero();
        assertThat(replies).hasSize(5);
    }

    @Test
    void closePreservesCompletedResultsAndWaitsForTransferBeforeAcknowledgment(@TempDir Path dir)
            throws Exception {
        var writer = new MarketWriter(null, dir);
        var committed = new CountDownLatch(1);
        var value = writer.transfer(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                () -> new MarketWriter.Payment<>(1, 2, () -> 17)).toCompletableFuture();
        var acknowledgments = new ArrayList<Integer>();
        writer.submit(() -> {
            committed.countDown();
            return 3;
        }, (count, error) -> acknowledgments.add(count));
        assertThat(committed.await(5, TimeUnit.SECONDS)).isTrue();
        writer.close();
        writer.close();
        assertThat(value.join()).isEqualTo(17);
        assertThat(acknowledgments).containsExactly(3);
    }

    @Test
    void failedPaymentReleasesSettlementAndLaterTransfers(@TempDir Path directory) throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var settlement = new CountDownLatch(1);
        var drained = new CountDownLatch(1);
        try (var writer = new MarketWriter(null, directory)) {
            var failed = writer.transfer(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                    () -> new MarketWriter.Payment<>(1, 2, () -> {
                        started.countDown();
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ex) {
                            throw new IllegalStateException(ex);
                        }
                        throw new IllegalStateException("disconnected");
                    }));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            writer.submitAsync(() -> { settlement.countDown(); return true; });
            var next = writer.transfer(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                    () -> new MarketWriter.Payment<>(3, 4, settlement::getCount));
            writer.submit(() -> { drained.countDown(); return true; }, (ignored, error) -> {});
            try {
                assertThat(settlement.await(100, TimeUnit.MILLISECONDS)).isFalse();
            } finally {
                release.countDown();
            }
            assertThat(drained.await(5, TimeUnit.SECONDS)).isTrue();
            writer.dispatch();
            assertThat(failed.toCompletableFuture()).isCompletedExceptionally();
            assertThat(next.toCompletableFuture().join()).isZero();
        }
    }

    @Test
    void independentPaymentsOverlapAndAliasesAndSettlementWait(@TempDir Path directory) throws Exception {
        var started = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var alias = new CountDownLatch(1);
        var settled = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        try (var writer = new MarketWriter(null, directory)) {
            java.util.function.Supplier<Boolean> slow = () -> {
                started.countDown();
                try {
                    return release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    throw new IllegalStateException(ex);
                }
            };
            var first = writer.transfer(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                    () -> new MarketWriter.Payment<>(1, 2, slow));
            writer.transfer(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                    () -> new MarketWriter.Payment<>(3, 4, () -> { started.countDown(); return true; }));
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                writer.transfer(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                        () -> new MarketWriter.Payment<>(2, 5, () -> { alias.countDown(); return true; }));
                writer.submitAsync(() -> { settled.countDown(); return true; });
                writer.submit(() -> { finished.countDown(); return true; }, (ignored, error) -> {});
                assertThat(alias.await(100, TimeUnit.MILLISECONDS)).isFalse();
                assertThat(settled.getCount()).isOne();
            } finally {
                release.countDown();
            }
            assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(alias.getCount()).isZero();
            assertThat(settled.getCount()).isZero();
            assertThat(first.toCompletableFuture()).isNotDone();
            writer.dispatch();
            assertThat(first.toCompletableFuture().join()).isTrue();
        }
    }

    @Test
    void stalledWriterBoundsTrafficButAllowsPreviewsAndDurableWork(@TempDir Path directory) throws Exception {
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        var previewRead = new CountDownLatch(1);
        var drained = new CountDownLatch(1);
        try (var writer = new MarketWriter(null, directory)) {
            writer.submit(() -> {
                started.countDown();
                try {
                    return release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    throw new IllegalStateException(ex);
                }
            }, (ignored, error) -> {});
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            var accepted = new ArrayList<java.util.concurrent.CompletableFuture<Integer>>();
            for (int i = 0; i < MarketWriter.REQUEST_LIMIT; i++) {
                accepted.add(writer.submitAsync(() -> 1).toCompletableFuture());
            }
            for (int i = 0; i < 1000; i++) {
                assertThat(writer.submitAsync(() -> { throw new AssertionError("ran rejected work"); })
                        .toCompletableFuture()).isCompletedExceptionally();
            }
            var preview = writer.preview(() -> {
                previewRead.countDown();
                return Thread.currentThread().getName();
            }).toCompletableFuture();
            assertThat(previewRead.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(writer.status()).contains("payments 128/128", "previews 1/128", "admission refusals 1000");
            writer.submit(() -> { drained.countDown(); return true; }, (ignored, error) -> {});
            release.countDown();
            assertThat(drained.await(5, TimeUnit.SECONDS)).isTrue();
            writer.dispatch();
            assertThat(accepted).allSatisfy(f -> assertThat(f).isCompletedWithValue(1));
            assertThat(writer.status()).contains("payments 0/128");
            for (int i = 0; i < 100 && !preview.isDone(); i++) {
                Thread.sleep(5);
                writer.dispatch();
            }
            assertThat(preview).isCompletedWithValue("Treasury-preview");
            assertThat(writer.submitAsync(() -> 2).toCompletableFuture().isCompletedExceptionally()).isFalse();
        } finally {
            release.countDown();
        }
    }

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
