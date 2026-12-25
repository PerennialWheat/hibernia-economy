package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.schematic.TickScheduler;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tick scheduler backed by {@link MainThreadExecutor#executeLater(Runnable)}, which is drained
 * once per server tick. Repeating tasks run on the server thread, one tick apart.
 */
public final class MainThreadTickScheduler implements TickScheduler {

    private final MainThreadExecutor mainThread;

    public MainThreadTickScheduler(@NotNull MainThreadExecutor mainThread) {
        this.mainThread = mainThread;
    }

    @Override
    public @NotNull Cancellable repeating(@NotNull Runnable task) {
        AtomicBoolean cancelled = new AtomicBoolean();
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (cancelled.get()) {
                    return;
                }
                task.run();
                if (!cancelled.get()) {
                    mainThread.executeLater(this);
                }
            }
        };
        mainThread.executeLater(tick);
        return () -> cancelled.set(true);
    }
}
