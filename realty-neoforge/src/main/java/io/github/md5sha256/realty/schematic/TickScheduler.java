package io.github.md5sha256.realty.schematic;

import org.jetbrains.annotations.NotNull;

/**
 * The one thing {@link TickSlicedCopy} needs from the platform scheduler, narrowed to a
 * single method so the copy can be tested by driving ticks by hand.
 */
public interface TickScheduler {

    @FunctionalInterface
    interface Cancellable {
        void cancel();
    }

    /**
     * Runs {@code task} once per tick until the returned handle is cancelled.
     */
    @NotNull Cancellable repeating(@NotNull Runnable task);
}
