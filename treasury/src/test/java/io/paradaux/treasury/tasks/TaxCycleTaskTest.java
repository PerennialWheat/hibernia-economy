package io.paradaux.treasury.tasks;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.model.tax.TaxCycleType;
import io.paradaux.treasury.services.TaxCycleRegistry;
import io.paradaux.treasury.services.TaxWebhookService;
import org.junit.jupiter.api.Test;

class TaxCycleTaskTest {

    private final TaxApi taxApi = mock(TaxApi.class);
    private final TaxCycleRegistry registry = mock(TaxCycleRegistry.class);
    private final TaxWebhookService webhook = mock(TaxWebhookService.class);
    private final HiberniaScheduler scheduler = mock(HiberniaScheduler.class);

    @Test
    void nextRunIsScheduledWhenEndingTheSessionThrows() {
        when(registry.endSession()).thenThrow(new IllegalStateException("database unavailable"));
        TaxCycleTask task = org.mockito.Mockito.spy(TaxCycleTask.daily(scheduler, taxApi, registry, webhook, 3));
        org.mockito.Mockito.doNothing().when(task).postCycle(any(), any());
        task.scheduleNext();

        assertThatCode(task::run).doesNotThrowAnyException();

        verify(scheduler, times(2)).runLater(anyLong(), any(Runnable.class));
        verify(registry, times(2)).notifyNextFire(eq(TaxCycleType.DAILY), any());
    }

    @Test
    void nextRunIsScheduledWhenAHandlerThrows() {
        TaxCycleTask task = org.mockito.Mockito.spy(TaxCycleTask.daily(scheduler, taxApi, registry, webhook, 3));
        org.mockito.Mockito.doThrow(new IllegalStateException("handler failed")).when(task).postCycle(any(), any());
        task.scheduleNext();

        assertThatCode(task::run).doesNotThrowAnyException();

        verify(scheduler, times(2)).runLater(anyLong(), any(Runnable.class));
        verify(registry).endSession();
    }
}
