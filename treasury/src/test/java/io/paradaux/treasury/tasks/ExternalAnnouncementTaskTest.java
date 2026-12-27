package io.paradaux.treasury.tasks;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.paradaux.treasury.services.impl.ExternalAnnouncementService;
import org.junit.jupiter.api.Test;

class ExternalAnnouncementTaskTest {
    @Test
    void schedulesOffThreadAtTheConfiguredInterval() {
        var scheduler = mock(io.paradaux.hibernia.framework.platform.HiberniaScheduler.class);
        new ExternalAnnouncementTask(mock(ExternalAnnouncementService.class)).schedule(scheduler, 10);
        verify(scheduler).runTimer(eq(200L), eq(200L), any(Runnable.class));
    }
}
