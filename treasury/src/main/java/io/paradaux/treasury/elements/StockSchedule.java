package io.paradaux.treasury.elements;

import java.util.LinkedHashSet;
import java.util.function.Consumer;

/** Server-thread work list. A hot shop occupies one slot regardless of the number of changes. */
final class StockSchedule<K> {
    private final LinkedHashSet<K> dirty = new LinkedHashSet<>();
    private LinkedHashSet<K> recovery = new LinkedHashSet<>();
    private LinkedHashSet<K> next = new LinkedHashSet<>();
    private int ticks;
    private int interval;
    private int size;

    // New listings have just been measured. Include them in the next complete sweep.
    void track(K key) {
        if (!recovery.contains(key)) next.add(key);
    }

    void forget(K key) {
        dirty.remove(key);
        recovery.remove(key);
        next.remove(key);
    }

    void changed(K key) {
        dirty.add(key);
    }

    void clear() {
        dirty.clear();
        recovery.clear();
        next.clear();
        ticks = 0;
    }

    void tick(int seconds, Consumer<K> refresh) {
        // Apply configuration changes at the next sweep. A shorter interval must not
        // make every outstanding shop due in the same tick.
        if (ticks >= interval || ticks == 0) {
            interval = Math.clamp(seconds, 20, 86400) * 20;
            ticks = 0;
            var drained = recovery;
            recovery = next;
            next = drained;
            size = recovery.size();
        }
        int count = Math.min(32, dirty.size());
        for (int i = 0; i < count && !dirty.isEmpty(); i++) {
            K key = dirty.removeFirst();
            if (recovery.remove(key)) next.add(key);
            refresh.accept(key);
        }
        // Spread the sweep across the entire interval, including small registries.
        int due = (int) ((long) size * ++ticks / interval) - (size - recovery.size());
        for (int i = 0; i < due && !recovery.isEmpty(); i++) {
            K key = recovery.removeFirst();
            next.add(key);
            if (!dirty.contains(key)) refresh.accept(key);
        }
    }
}
