package io.paradaux.treasury.tasks;

import io.paradaux.treasury.services.impl.ExternalAnnouncementService;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;

/** Runs {@link ExternalAnnouncementService} off the main thread at a fixed interval (ADT-310). */
public class ExternalAnnouncementTask implements Runnable {
    private final ExternalAnnouncementService service;

    public ExternalAnnouncementTask(ExternalAnnouncementService service) {
        this.service = service;
    }

    public void schedule(HiberniaScheduler scheduler, int intervalSeconds) {
        long periodTicks = Math.max(1, intervalSeconds) * 20L;
        scheduler.runTimer(periodTicks, periodTicks, this);
    }

    @Override
    public void run() {
        service.runOnce();
    }
}
