package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import net.minecraft.server.MinecraftServer;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;

/**
 * Runs tasks on the server thread. Tasks queued from database threads are drained at the end of
 * every server tick; tasks submitted while already on the server thread run inline.
 */
public final class MainThreadExecutor implements Executor {

    private final Queue<Runnable> queue = new ConcurrentLinkedQueue<>();
    private final Queue<Runnable> nextTick = new ConcurrentLinkedQueue<>();
    private volatile Thread serverThread;

    public void attach(MinecraftServer server) {
        this.serverThread = server == null ? null : server.getRunningThread();
        if (server != null) {
            drain();
        }
    }

    @Override
    public void execute(Runnable command) {
        if (Thread.currentThread() == serverThread) {
            runSafely(command);
        } else {
            queue.add(command);
        }
    }

    /** Queues a task for a later tick even when called on the server thread or during a drain. */
    public void executeLater(Runnable command) {
        nextTick.add(command);
    }

    /** Drains queued tasks; called from the server tick event. */
    public void drain() {
        // Move tasks scheduled since the last tick into the active queue first. Tasks added by
        // executeLater while this drain is running stay in nextTick and wait for the next tick.
        Runnable task;
        while ((task = nextTick.poll()) != null) {
            queue.add(task);
        }
        while ((task = queue.poll()) != null) {
            runSafely(task);
        }
    }

    private static void runSafely(Runnable task) {
        try {
            task.run();
        } catch (Throwable failure) {
            Realty.LOGGER.log(java.util.logging.Level.SEVERE, "A Realty main-thread task failed", failure);
        }
    }
}
