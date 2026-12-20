package io.paradaux.treasury.tasks;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.services.SalaryService;

/**
 * Repeating government-salary payout.
 *
 * <p>Planning runs on the server thread (so reading the online-player list and
 * permission groups is safe), then hands the actual ledger transfers to an async
 * task so the DB work never stalls the server tick. The government account is an
 * unlimited faucet, so payouts don't depend on its balance.
 */
public class SalaryTask {

    private final HiberniaScheduler scheduler;
    private final SalaryService salaryService;

    public SalaryTask(HiberniaScheduler scheduler, SalaryService salaryService) {
        this.scheduler = scheduler;
        this.salaryService = salaryService;
    }

    /**
     * Schedule the recurring payout. Period (and initial delay) is the configured
     * interval converted from seconds to server ticks (20 ticks/second).
     */
    public void schedule(long intervalSeconds) {
        long periodTicks = Math.max(1L, intervalSeconds * 20L);
        scheduler.runTimer(periodTicks, periodTicks, this::run);
    }

    public void run() {
        scheduler.runSync(() -> {
            SalaryService.Payroll plan = salaryService.preparePayroll();
            if (plan.payments().isEmpty()) {
                return;
            }
            scheduler.runAsync(() -> salaryService.payoutPayroll(plan));
        });
    }
}
