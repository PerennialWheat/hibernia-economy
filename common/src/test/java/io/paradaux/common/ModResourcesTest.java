package io.paradaux.common;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

class ModResourcesTest {
    @Test
    void partialStartupClosesPoolEvenBeforeInjectorExists() {
        var resources = new ModResources();
        var calls = new ArrayList<String>();
        resources.onStop(() -> calls.add("pool"));
        resources.drain(Logger.getAnonymousLogger(), new IllegalStateException());
        resources.drain(Logger.getAnonymousLogger(), null);
        assertEquals(java.util.List.of("pool"), calls);
    }

    @Test
    void workerFailureCannotMaskStartupOrPreventPoolClose() {
        var resources = new ModResources();
        var events = new ArrayList<String>();
        var cause = new LinkageError();
        var startup = new IllegalStateException();
        resources.onStop(() -> events.add("pool"));
        resources.onStop(() -> {
            events.add("worker");
            throw cause;
        });
        resources.drain(Logger.getAnonymousLogger(), startup);
        assertEquals(java.util.List.of("worker", "pool"), events);
        assertArrayEquals(new Throwable[] {cause}, startup.getSuppressed());
    }

    @Test
    void normalStopAndRepeatedFailureStillDrainEarlierResources() {
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        var failure = new IllegalStateException("startup");
        for (Throwable startup : new Throwable[] {null, failure}) {
            var resources = new ModResources();
            var calls = new ArrayList<String>();
            resources.onStop(() -> calls.add("pool"));
            resources.onStop(() -> {
                throw failure;
            });
            resources.drain(logger, startup);
            assertEquals(java.util.List.of("pool"), calls);
        }
    }
}
