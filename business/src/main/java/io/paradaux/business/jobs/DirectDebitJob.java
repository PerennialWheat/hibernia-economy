package io.paradaux.business.jobs;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.services.DirectDebitService;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class DirectDebitJob implements Runnable {

    private static final long INTERVAL_TICKS = 60L * 20L;

    private final DirectDebitService debits;
    private final HiberniaScheduler scheduler;
    private final AtomicBoolean running = new AtomicBoolean();

    @Inject
    public DirectDebitJob(DirectDebitService debits, HiberniaScheduler scheduler) {
        this.debits = debits;
        this.scheduler = scheduler;
    }

    @Override
    public void run() {
        // A pass that outlasts the interval must not overlap the next one (ADT-304).
        if (!running.compareAndSet(false, true)) return;
        try {
            DirectDebitService.JobResult result = debits.runJob();
            if (!result.isEmpty()) {
                log.info(
                        "[Business] Direct debits: {} collected, {} failed, {} recovered, {} proposals expired.",
                        result.collected(),
                        result.failed(),
                        result.recovered(),
                        result.expired());
            }
        } catch (RuntimeException e) {
            log.warn("[Business] Direct debit job failed: {}", e.getMessage(), e);
        } finally {
            running.set(false);
        }
    }

    public void schedule() {
        scheduler.runTimer(INTERVAL_TICKS, INTERVAL_TICKS, this);
    }
}
