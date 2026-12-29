package io.paradaux.treasury.deployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TasklieDeploymentListenerTest {
    private static final String VERSION = "2026.12.1.1-g0123456789ab";
    private final Map<String, String> members = new HashMap<>(Map.of(
            "treasury", VERSION, "business", VERSION, "treasuryapi", VERSION, "elements_economy", "independent"));
    private final TasklieDeployment deployment = mock(TasklieDeployment.class);
    private final HiberniaScheduler scheduler = mock(HiberniaScheduler.class);
    private final TasklieDeploymentListener listener = new TasklieDeploymentListener(
            Logger.getAnonymousLogger(), VERSION, deployment, scheduler, members::get);
    private Runnable tick;
    private Runnable async;

    @BeforeEach
    void setUp() {
        doAnswer(call -> tick = call.getArgument(2)).when(scheduler).runTimer(eq(1L), eq(1200L), any());
        doAnswer(call -> async = call.getArgument(0)).when(scheduler).runAsync(any());
    }

    @Test
    void waitsForServerLoadAndSendsOffThreadOnce() {
        verifyNoInteractions(scheduler, deployment);
        listener.onServerStarted();
        listener.onServerStarted();
        verify(scheduler).runTimer(eq(1L), eq(1200L), any());
        tick.run();
        verifyNoInteractions(deployment);
        when(deployment.send()).thenReturn(TasklieDeployment.Result.ACCEPTED);
        async.run();
        tick.run();
        verify(deployment).send();
        verify(scheduler).runAsync(any());
    }

    @Test
    void missingOrMixedModNeverReportsLive() {
        for (String version : new String[] {null, "old"}) {
            members.put("business", version);
            new TasklieDeploymentListener(Logger.getAnonymousLogger(), VERSION, deployment, scheduler, members::get)
                    .onServerStarted();
            tick.run();
            assertThat(async).isNull();
        }
        verifyNoInteractions(deployment);
    }

    @Test
    void retriesAreBoundedAndDoNotOverlap() {
        when(deployment.send()).thenReturn(TasklieDeployment.Result.RETRY);
        listener.onServerStarted();
        for (int attempt = 0; attempt < 10; attempt++) {
            tick.run();
            tick.run();
            async.run();
        }
        tick.run();
        verify(deployment, times(10)).send();
        verify(scheduler, times(10)).runAsync(any());
    }

    @Test
    void rechecksModHealthBeforeRetry() {
        when(deployment.send()).thenReturn(TasklieDeployment.Result.RETRY);
        listener.onServerStarted();
        tick.run();
        async.run();
        members.remove("treasuryapi");
        tick.run();
        verify(deployment).send();
        verify(scheduler).runAsync(any());
    }

    @Test
    void reportingIsOptIn() {
        var mod = mock(HiberniaMod.class);
        TasklieDeploymentListener.register(mod, YamlConfig.empty(), scheduler, VERSION);
        verifyNoInteractions(mod, scheduler, deployment);
    }
}
