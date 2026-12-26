package io.paradaux.treasury.elements;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.function.Consumer;

/** Server-thread work list. A hot shop occupies one slot regardless of the number of changes. */
final class StockSchedule<K> {
    private final LinkedHashSet<K> dirty = new LinkedHashSet<>();
    private final LinkedHashSet<K> recovery = new LinkedHashSet<>();
    private int ticks;
    private int size;

    void changed(K key) {
        dirty.add(key);
    }

    void clear() {
        dirty.clear();
        recovery.clear();
        ticks = 0;
    }

    void tick(Collection<K> keys, int seconds, Consumer<K> refresh) {
        int interval = Math.clamp(seconds, 20, 86400) * 20;
        if (ticks == 0 || ticks >= interval) {
            ticks = 0;
            recovery.clear();
            recovery.addAll(keys);
            size = recovery.size();
        }
        int count = Math.min(32, dirty.size());
        for (int i = 0; i < count; i++) {
            K key = dirty.removeFirst();
            recovery.remove(key);
            refresh.accept(key);
        }
        // Spread the sweep across the entire interval, including small registries.
        int due = (int) ((long) size * ++ticks / interval) - (size - recovery.size());
        for (int i = 0; i < due; i++) {
            K key = recovery.removeFirst();
            if (!dirty.contains(key)) refresh.accept(key);
        }
    }
}
