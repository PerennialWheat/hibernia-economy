package io.paradaux.treasuryapi.tasks;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasuryapi.TreasuryAPI;
import net.luckperms.api.LuckPermsProvider;
import io.paradaux.treasuryapi.mappers.ExplorerGroupMapper;
import io.paradaux.treasuryapi.services.DerivedGroupReconciliation;
import java.util.logging.Logger;
import net.luckperms.api.LuckPerms;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

class ReconciliationSchedulingTest {
    @Test
    void shutdownBeforeAndAfterInjectorCreationIsIdempotent() throws Exception {
        var plugin = mock(TreasuryAPI.class);
        var shutdown = TreasuryAPI.class.getDeclaredMethod("shutdown", Throwable.class);
        shutdown.setAccessible(true);
        var resources = new io.paradaux.common.ModResources();
        var owned = TreasuryAPI.class.getDeclaredField("resources");
        owned.setAccessible(true);
        owned.set(plugin, resources);
        shutdown.invoke(plugin, new IllegalStateException("before injector"));

        var injector = mock(com.google.inject.Injector.class);
        var scheduler = mock(HiberniaScheduler.class);
        resources.onStop(scheduler::shutdown);
        var field = TreasuryAPI.class.getDeclaredField("injector");
        field.setAccessible(true);
        field.set(plugin, injector);
        var logger = TreasuryAPI.class.getDeclaredField("logger");
        logger.setAccessible(true);
        logger.set(plugin, Logger.getLogger("shutdown-test"));
        shutdown.invoke(plugin, new IllegalStateException("after injector"));
        shutdown.invoke(plugin, (Object) null);
        org.junit.jupiter.api.Assertions.assertNull(field.get(plugin));
        verifyNoInteractions(injector);
        verify(scheduler).shutdown();
    }

    @ParameterizedTest
    @CsvSource({"1800,1800", "7200,1800", "60,60", "0,1", "-1,1"})
    void bothSourcesRefreshOnRealSecondsWithoutServerTicks(long configured, long expected) {
        TreasuryAPI plugin = mock(TreasuryAPI.class);
        when(plugin.logger()).thenReturn(Logger.getLogger("schedule-test"));
        var scheduler = mock(HiberniaScheduler.class);
        var mapper = mock(ExplorerGroupMapper.class);
        var derived = mock(DerivedGroupReconciliation.class);
        new GroupReconciliationTask(plugin, mapper).schedule(scheduler, configured);
        new DerivedGroupReconciliationTask(plugin, derived).schedule(scheduler, configured);

        // Framework timers use wall time in 50 ms units. Leave ten seconds for LP registration.
        var callbacks = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(2)).runTimer(eq(200L), eq(expected * 20), callbacks.capture());
        verifyNoInteractions(mapper, derived);
        try (var provider = mockStatic(LuckPermsProvider.class)) {
            var lp = mock(LuckPerms.class);
            provider.when(LuckPermsProvider::get).thenReturn(lp);
            callbacks.getAllValues().forEach(Runnable::run);
            verify(mapper).listSyncedGroups();
            verify(derived).reconcile();
        }
    }
}
