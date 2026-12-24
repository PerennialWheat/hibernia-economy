package io.paradaux.business.threading;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/** Small server-thread reads only: never submit database work or wait for a worker here. */
@Singleton
public class MainThreadAccess {
    private final HiberniaScheduler scheduler;

    @Inject
    public MainThreadAccess(HiberniaScheduler scheduler) {
        this.scheduler = scheduler;
    }

    public <T> T read(Supplier<T> read) {
        if (scheduler.isMainThread()) {
            return read.get();
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        scheduler.runSync(() -> {
            try {
                future.complete(read.get());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading server state", e);
        } catch (TimeoutException e) {
            throw new IllegalStateException("Timed out waiting for server state", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Could not read server state", e.getCause());
        }
    }

    public void execute(Runnable action) {
        scheduler.runSync(action);
    }
}
