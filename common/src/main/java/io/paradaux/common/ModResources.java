package io.paradaux.common;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Owned by one mod on the lifecycle thread. Register resources as soon as they are acquired. */
public final class ModResources {
    private final Deque<Runnable> cleanup = new ArrayDeque<>();

    public void onStop(Runnable action) {
        cleanup.push(action);
    }

    /** Drain even after partial startup. Preserve the startup exception for the loader. */
    @SuppressWarnings("ReferenceEquality") // Throwable forbids self-suppression by identity.
    public void drain(Logger logger, Throwable startupFailure) {
        while (!cleanup.isEmpty()) {
            try {
                cleanup.pop().run();
            } catch (RuntimeException | Error failure) {
                if (startupFailure != null && startupFailure != failure) {
                    startupFailure.addSuppressed(failure);
                } else {
                    logger.log(Level.WARNING, "Mod cleanup failed", failure);
                }
            }
        }
    }
}
