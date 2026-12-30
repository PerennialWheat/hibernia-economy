package io.paradaux.treasury.elements;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StockScheduleTest {
    @Test
    void rebuildCountExcludesRepeatedHintsDirtyReadsAndRetiredShops() {
        var schedule = new StockSchedule<Integer>(() -> 0);
        schedule.rebuild(1);
        schedule.rebuild(1);
        schedule.rebuild(2);
        schedule.rebuild(3);
        schedule.changed(4);
        assertThat(schedule.awaitingRebuild()).isEqualTo(3);
        schedule.track(1);
        schedule.forget(2);
        assertThat(schedule.awaitingRebuild()).isOne();
        schedule.tick(60, ignored -> {});
        assertThat(schedule.awaitingRebuild()).isZero();
    }

    @Test
    void chunkBurstYieldsWithoutDroppingOrStarvingWork() {
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var schedule = new StockSchedule<Integer>(clock::get);
        IntStream.range(0, 400).forEach(schedule::changed);
        schedule.rebuild(-1);
        var seen = new ArrayList<Integer>();
        java.util.function.Consumer<Integer> slow = key -> {
            seen.add(key);
            clock.addAndGet(750_000);
        };
        schedule.tick(60, slow);
        assertThat(seen).containsExactly(0, 1, 2, -1);
        for (int i = 0; i < 134; i++) schedule.tick(60, slow);
        assertThat(seen).hasSize(401).doesNotHaveDuplicates();
    }

    @Test
    void slowRecoveryYieldsWithoutDroppingTheTailOrRotatingEarly() {
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var schedule = new StockSchedule<Integer>(clock::get);
        IntStream.range(0, 2000).forEach(schedule::track);
        var seen = new ArrayList<Integer>();
        for (int tick = 0; tick < 1000; tick++) {
            int before = seen.size();
            schedule.tick(20, key -> {
                seen.add(key);
                clock.addAndGet(1_100_000);
            });
            assertThat(seen.size() - before).isEqualTo(2);
        }
        assertThat(seen).containsExactlyElementsOf(IntStream.range(0, 2000).boxed().toList());
        seen.clear();
        schedule.tick(20, seen::add);
        assertThat(seen).containsExactly(0, 1, 2, 3, 4);
    }

    @Test
    void firstSweepAfterRebuildFitsOneConfiguredInterval() {
        for (int seconds : new int[]{20, 60, 300}) {
            var schedule = new StockSchedule<Integer>();
            int shops = 400;
            IntStream.range(0, shops).forEach(schedule::rebuild);
            int[] built = {0};
            while (built[0] < shops) {
                schedule.tick(seconds, key -> {
                    schedule.track(key);
                    built[0]++;
                });
            }
            var seen = new ArrayList<Integer>();
            for (int tick = 1; tick <= seconds * 20; tick++) {
                schedule.tick(seconds, seen::add);
                assertThat(seen.size()).isEqualTo(shops * tick / (seconds * 20));
            }
            assertThat(seen).doesNotHaveDuplicates().hasSize(shops);
        }
    }

    @Test
    void reloadSpreadsListingsAndSkipsEditsRemovalsAndSupersededWork() {
        var schedule = new StockSchedule<Integer>();
        schedule.rebuild(-1);
        schedule.clear();
        IntStream.range(0, 5000).forEach(schedule::rebuild);
        schedule.track(1);
        schedule.forget(2);
        schedule.changed(3);
        var seen = new ArrayList<Integer>();
        for (int i = 0; i < 5000 && seen.size() < 4998; i++) {
            int before = seen.size();
            schedule.tick(300, seen::add);
            assertThat(seen.size() - before).isBetween(1, 8);
        }
        assertThat(seen).hasSize(4998).doesNotHaveDuplicates().doesNotContain(-1, 1, 2);
    }

    @Test
    void hotShopsAreDeduplicatedAndDoNotStarveRecovery() {
        var schedule = new StockSchedule<Integer>();
        var keys = IntStream.range(0, 100).boxed().toList();
        keys.forEach(schedule::track);
        var seen = new ArrayList<Integer>();
        for (int i = 0; i < 100; i++) schedule.changed(0);
        keys.subList(0, 70).forEach(schedule::changed);
        schedule.tick(20, seen::add);
        assertThat(seen).containsExactlyElementsOf(keys.subList(0, 32));
        for (int i = 1; i < 400; i++) schedule.tick(20, seen::add);
        assertThat(seen).containsExactlyElementsOf(keys);
        schedule.changed(0);
        schedule.clear();
        schedule.tick(20, seen::add);
        assertThat(seen).hasSize(100);
    }

    @Test
    void changesDuringSweepDoNotLoseOrResurrectListings() {
        var schedule = new StockSchedule<Integer>();
        schedule.track(1);
        schedule.track(2);
        var seen = new ArrayList<Integer>();
        for (int i = 0; i < 200; i++) schedule.tick(20, seen::add);
        assertThat(seen).containsExactly(1);
        schedule.forget(1);
        schedule.changed(2);
        schedule.forget(2);
        schedule.track(3);
        for (int i = 0; i < 1000; i++) schedule.tick(20, seen::add);
        assertThat(seen).containsExactly(1, 3, 3);
    }

    @Test
    void reducingIntervalDoesNotDumpTheRemainingSweepIntoOneTick() {
        var schedule = new StockSchedule<Integer>();
        IntStream.range(0, 6000).forEach(schedule::track);
        var seen = new ArrayList<Integer>();
        for (int tick = 0; tick < 6000; tick++) {
            schedule.tick(tick < 500 ? 300 : 20, seen::add);
            assertThat(seen.size()).isEqualTo(tick + 1);
        }
        schedule.tick(20, seen::add);
        assertThat(seen.size()).isEqualTo(6015);
    }

    // Simulated 5-minute window. One offer per shop. Timings exclude Minecraft and SQL.
    @Test
    void compareInventoryWorkForIdleShopsAndOneBurst() {
        for (int count : new int[] {100, 1000, 5000}) {
            var keys = IntStream.range(0, count).boxed().toList();
            int[][] inventories = new int[count][54];
            for (int[] inventory : inventories) Arrays.fill(inventory, 1);
            for (boolean legacy : new boolean[] {true, false}) {
                var schedule = new StockSchedule<Integer>();
                if (!legacy) keys.forEach(schedule::track);
                int[] stock = new int[count];
                Arrays.fill(stock, 54);
                inventories[0][0] = 1;
                int[] scans = {0}, writes = {0}, latency = {-1};
                long[] nanos = new long[6000];
                int peak = 0;
                var queue = new java.util.ArrayDeque<Integer>();
                int budget = Math.ceilDiv(count, 400);
                for (int tick = 0; tick < nanos.length; tick++) {
                    long start = System.nanoTime();
                    if (tick == 10) {
                        inventories[0][0]++;
                        if (!legacy) for (int n = 0; n < 100; n++) schedule.changed(0);
                    }
                    int before = scans[0];
                    int now = tick;
                    java.util.function.Consumer<Integer> scan = key -> {
                        scans[0]++;
                        int sum = 0;
                        for (int slot : inventories[key]) sum += slot;
                        if (legacy || stock[key] != sum) writes[0]++;
                        if (stock[key] != sum) latency[0] = now - 10;
                        stock[key] = sum;
                    };
                    if (!legacy) schedule.tick(300, scan);
                    else {
                        // Previous scheduler in steady state, starting on a sweep boundary.
                        if (tick % 400 == 0) queue.addAll(keys);
                        for (int i = 0; i < budget && !queue.isEmpty(); i++) scan.accept(queue.removeFirst());
                    }
                    nanos[tick] = System.nanoTime() - start;
                    peak = Math.max(peak, scans[0] - before);
                }
                Arrays.sort(nanos);
                System.out.printf("shops=%d legacy=%s scans=%d peak=%d rows=%d lagTicks=%d maxNs=%d%n",
                        count, legacy, scans[0], peak, writes[0], latency[0], nanos[5999]);
                if (legacy) assertThat(scans[0]).isEqualTo(count * 15);
                else assertThat(scans[0]).isBetween(count, count + 1);
                assertThat(writes[0]).isEqualTo(legacy ? count * 15 : 1);
                assertThat(latency[0]).isEqualTo(legacy ? 390 : 0);
                assertThat(peak).isLessThanOrEqualTo(legacy ? budget : 2);
            }
        }
    }
}
