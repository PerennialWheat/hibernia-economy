package io.paradaux.treasury.tasks;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.services.AccountResolutionAuditService;
import java.util.List;
import org.junit.jupiter.api.Test;

class AccountResolutionAuditTaskTest {
    @Test
    void schedulesOffThreadAtStartupAndDaily() {
        var scheduler = mock(HiberniaScheduler.class);
        var audit = mock(AccountResolutionAuditService.class);
        new AccountResolutionAuditTask(audit).schedule(scheduler);
        var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTimer(eq(1L), eq(1728000L), task.capture());
        verify(audit, org.mockito.Mockito.never()).findCollisions();
        task.getValue().run();
        verify(audit).findCollisions();
    }

    @Test
    void failedQueryDoesNotCancelFutureAudits() {
        var audit = mock(AccountResolutionAuditService.class);
        when(audit.findCollisions())
                .thenThrow(new IllegalStateException("database unavailable"))
                .thenReturn(List.of());
        var task = new AccountResolutionAuditTask(audit);
        assertThatCode(task::run).doesNotThrowAnyException();
        assertThatCode(task::run).doesNotThrowAnyException();
        verify(audit, times(2)).findCollisions();
    }
}
