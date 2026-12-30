package io.paradaux.treasury.elements;

import java.util.LinkedHashSet;
import java.util.function.Consumer;

/** Server-thread work list. A hot shop occupies one slot regardless of the number of changes. */
final class StockSchedule<K> {
    private static final long BUDGET_NANOS = 2_000_000L;
    private final java.util.function.LongSupplier clock;

    StockSchedule() {
        this(System::nanoTime);
    }

    StockSchedule(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    private final LinkedHashSet<K> rebuild = new LinkedHashSet<>();
    private final LinkedHashSet<K> dirty = new LinkedHashSet<>();
    private LinkedHashSet<K> recovery = new LinkedHashSet<>();
    private LinkedHashSet<K> next = new LinkedHashSet<>();
    private int ticks;
    private int interval;
    private int size;

    int awaitingRebuild() {
        return rebuild.size();
    }

    void rebuild(K key) {
        rebuild.add(key);
    }

    // New listings have just been measured. Include them in the next complete sweep.
    void track(K key) {
        rebuild.remove(key);
        if (!recovery.contains(key)) next.add(key);
    }

    void forget(K key) {
        rebuild.remove(key);
        dirty.remove(key);
        recovery.remove(key);
        next.remove(key);
    }

    void changed(K key) {
        if (!rebuild.contains(key)) dirty.add(key);
    }

    void clear() {
        rebuild.clear();
        dirty.clear();
        recovery.clear();
        next.clear();
        ticks = 0;
    }

    void tick(int seconds, Consumer<K> refresh) {
        // Apply configuration changes at the next sweep. A shorter interval must not
        // make every outstanding shop due in the same tick.
        // A reload initially has no tracked shops. Start the first real sweep once
        // the rebuild drains instead of spending an entire interval on an empty set.
        if ((ticks >= interval && recovery.isEmpty()) || ticks == 0 || (size == 0 && rebuild.isEmpty() && !next.isEmpty())) {
            interval = Math.clamp(seconds, 20, 86400) * 20;
            ticks = 0;
            var drained = recovery;
            recovery = next;
            next = drained;
            size = recovery.size();
        }
        // Chunk loads can mark hundreds of modded inventories at once. Allow
        // one refresh for progress, then yield. Recovery retains its own cadence.
        long start = clock.getAsLong();
        int count = Math.min(32, dirty.size());
        for (int i = 0; i < count && !dirty.isEmpty(); i++) {
            K key = dirty.removeFirst();
            if (recovery.remove(key)) next.add(key);
            refresh.accept(key);
            if (clock.getAsLong() - start >= BUDGET_NANOS) break;
        }
        // Bound registry reloads by both count and elapsed time. A single SQL call can overrun.
        if (!rebuild.isEmpty()) {
            // Always allow a rebuild entry so sustained changes cannot starve it.
            for (int i = 0; i < 8 && !rebuild.isEmpty(); i++) {
                refresh.accept(rebuild.removeFirst());
                if (clock.getAsLong() - start >= BUDGET_NANOS) break;
            }
        }
        // Spread the sweep across the entire interval, including small registries.
        // If an expensive inventory pushes recovery past its target interval,
        // drain the remaining keys before rotating. Always allow one for progress.
        if (ticks < interval) ticks++;
        int due = (int) ((long) size * ticks / interval) - (size - recovery.size());
        for (int i = 0; i < Math.min(32, due) && !recovery.isEmpty(); i++) {
            K key = recovery.removeFirst();
            next.add(key);
            if (!dirty.contains(key)) refresh.accept(key);
            if (clock.getAsLong() - start >= BUDGET_NANOS) break;
        }
    }
}
