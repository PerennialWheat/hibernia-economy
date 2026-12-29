package io.paradaux.treasury.tasks;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.internal.model.salary.SalaryPayment;
import io.paradaux.treasury.services.SalaryService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SalaryTaskTest {

    private final SalaryService salaryService = mock(SalaryService.class);
    private final HiberniaScheduler scheduler = mock(HiberniaScheduler.class);

    private void runPlanning() {
        new SalaryTask(scheduler, salaryService).run();
        var planning = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runSync(planning.capture());
        verify(salaryService, never()).preparePayroll();
        planning.getValue().run();
    }

    @Test
    void timerUsesTheConfiguredIntervalForBothDelayAndPeriod() {
        new SalaryTask(scheduler, salaryService).schedule(900);
        verify(scheduler).runTimer(eq(18000L), eq(18000L), any());
    }

    @Test
    void emptyPayroll_schedulesNoPayout() {
        when(salaryService.preparePayroll()).thenReturn(new SalaryService.Payroll(List.of(), "Gov"));

        runPlanning();

        verify(scheduler, never()).runAsync(any());
        verify(salaryService, never()).payoutPayroll(any());
    }

    @Test
    void preparingThePayrollThrows_noPayoutIsScheduledAndTheErrorReachesTheScheduler() {
        when(salaryService.preparePayroll()).thenThrow(new IllegalStateException("permissions unavailable"));

        assertThatThrownBy(this::runPlanning).isInstanceOf(IllegalStateException.class);

        verify(scheduler, never()).runAsync(any());
        verify(salaryService, never()).payoutPayroll(any());
    }

    @Test
    void nonEmptyPayroll_isPaidOutOffTheMainThreadWithThePreparedPlan() {
        var payment = new SalaryPayment(java.util.UUID.randomUUID(), "worker", java.math.BigDecimal.TEN);
        var plan = new SalaryService.Payroll(List.of(payment), "Gov");
        when(salaryService.preparePayroll()).thenReturn(plan);

        runPlanning();

        var work = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runAsync(work.capture());
        verify(salaryService, never()).payoutPayroll(any());
        work.getValue().run();
        verify(salaryService).payoutPayroll(plan);
    }
}
