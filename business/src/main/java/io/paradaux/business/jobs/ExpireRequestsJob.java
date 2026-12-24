package io.paradaux.business.jobs;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.services.FirmRequestService;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class ExpireRequestsJob implements Runnable {

    private static final long JOB_INTERNAL_TICKS = 30L * 60L * 20L;

    private final FirmRequestService requests;
    private final HiberniaScheduler scheduler;

    @Inject
    public ExpireRequestsJob(FirmRequestService requests, HiberniaScheduler scheduler) {
        this.requests = requests;
        this.scheduler = scheduler;
    }

    @Override
    public void run() {
        FirmRequestService.ExpiryResult result = requests.expireStale();
        if (result.transfers() > 0 || result.invites() > 0) {
            log.info("[Business] Expired {} transfers and {} invites.", result.transfers(), result.invites());
        }
    }

    public void schedule() {
        scheduler.runTimer(0, JOB_INTERNAL_TICKS, this);
    }
}
