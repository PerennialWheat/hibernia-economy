package io.paradaux.treasury.tasks;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.events.TaxCycleBusEvent;
import io.paradaux.treasury.internal.model.tax.TaxCycleReport;
import io.paradaux.treasury.internal.utils.TaxCycleSchedule;
import io.paradaux.treasury.model.tax.TaxCycleType;
import io.paradaux.treasury.services.TaxCycleRegistry;
import io.paradaux.treasury.services.TaxWebhookService;
import lombok.extern.slf4j.Slf4j;
import net.neoforged.neoforge.common.NeoForge;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;

/**
 * NeoForge port of the tax-cycle scheduler: waits for the next configured fire
 * time, posts a {@link TaxCycleBusEvent}, then reschedules itself.
 */
@Slf4j
public class TaxCycleTask {

    private final HiberniaScheduler scheduler;
    private final TaxApi taxApi;
    private final TaxCycleRegistry cycleRegistry;
    private final TaxWebhookService webhookService;
    private final TaxCycleSchedule schedule;
    private final Clock clock;

    private Instant scheduledFire;

    private TaxCycleTask(
            HiberniaScheduler scheduler,
            TaxApi taxApi,
            TaxCycleRegistry cycleRegistry,
            TaxWebhookService webhookService,
            TaxCycleSchedule schedule,
            Clock clock) {
        this.scheduler = scheduler;
        this.taxApi = taxApi;
        this.cycleRegistry = cycleRegistry;
        this.webhookService = webhookService;
        this.schedule = schedule;
        this.clock = clock;
    }

    public static TaxCycleTask daily(
            HiberniaScheduler scheduler, TaxApi taxApi, TaxCycleRegistry registry,
            TaxWebhookService webhookService, int fireHour) {
        return new TaxCycleTask(
                scheduler, taxApi, registry, webhookService, TaxCycleSchedule.daily(fireHour), Clock.systemDefaultZone());
    }

    public static TaxCycleTask weekly(
            HiberniaScheduler scheduler, TaxApi taxApi, TaxCycleRegistry registry,
            TaxWebhookService webhookService, int fireHour, int fireDayOfWeek) {
        return new TaxCycleTask(
                scheduler, taxApi, registry, webhookService,
                TaxCycleSchedule.weekly(fireHour, fireDayOfWeek), Clock.systemDefaultZone());
    }

    public static TaxCycleTask monthly(
            HiberniaScheduler scheduler, TaxApi taxApi, TaxCycleRegistry registry,
            TaxWebhookService webhookService, int fireHour, int fireDayOfMonth) {
        return new TaxCycleTask(
                scheduler, taxApi, registry, webhookService,
                TaxCycleSchedule.monthly(fireHour, fireDayOfMonth), Clock.systemDefaultZone());
    }

    public void scheduleNext() {
        scheduleAfter(null);
    }

    private void scheduleAfter(Instant previousFire) {
        ZonedDateTime now = ZonedDateTime.now(clock);
        ZonedDateTime next = schedule.nextFireAfter(now, previousFire);
        scheduledFire = next.toInstant();
        long delayTicks = TaxCycleSchedule.delayTicks(now, next);

        log.info("{} cycle scheduled — next fire {} (~{}s from now)",
                schedule.cycleType(), scheduledFire, delayTicks / 20);

        cycleRegistry.notifyNextFire(schedule.cycleType(), scheduledFire);
        scheduler.runLater(delayTicks, this::run);
    }

    public void run() {
        try {
            fire();
        } catch (RuntimeException e) {
            log.warn("{} tax cycle run failed; the next cycle is still scheduled", schedule.cycleType(), e);
        } finally {
            // The task chain is the only scheduler, so it must always continue.
            TaxCycleTask next = new TaxCycleTask(scheduler, taxApi, cycleRegistry, webhookService, schedule, clock);
            next.scheduleAfter(scheduledFire);
        }
    }

    void postCycle(TaxCycleType cycleType, Instant periodStart) {
        NeoForge.EVENT_BUS.post(new TaxCycleBusEvent(cycleType, periodStart, taxApi));
    }

    private void fire() {
        TaxCycleType cycleType = schedule.cycleType();
        Instant periodStart = TaxCycleSchedule.periodStart(scheduledFire != null ? scheduledFire : clock.instant());
        log.info("Firing {} tax cycle (period start: {})", cycleType, periodStart);

        cycleRegistry.startSession(cycleType, periodStart, false, null);

        try {
            postCycle(cycleType, periodStart);
        } catch (RuntimeException e) {
            // Close the session so it does not linger on this thread.
            cycleRegistry.endSession();
            throw e;
        }

        TaxCycleReport report = cycleRegistry.endSession();
        if (report != null) {
            log.info("{} cycle complete: collected={} skipped={} failed={} total={}",
                    cycleType, report.collectedCount(), report.skippedCount(),
                    report.failedCount(), report.totalCollected());
            webhookService.sendCycleReport(report);
        }
    }
}
