package io.paradaux.business.jobs;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.services.FirmAccountService;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Repairs partial Treasury membership writes at startup and every minute (ADT-91). */
@Singleton
public class ReconcileAccountMembersJob implements Runnable {

    private static final Logger LOG = Logger.getLogger(ReconcileAccountMembersJob.class.getName());
    private static final long INTERVAL_TICKS = 60L * 20L;

    private final FirmAccountService accounts;
    private final HiberniaScheduler scheduler;
    private final AtomicBoolean running = new AtomicBoolean();

    @Inject
    public ReconcileAccountMembersJob(FirmAccountService accounts, HiberniaScheduler scheduler) {
        this.accounts = accounts;
        this.scheduler = scheduler;
    }

    @Override
    public void run() {
        if (!running.compareAndSet(false, true)) return;
        try {
            accounts.reconcileLinkedAccounts();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Membership recovery pass failed; will retry next minute.", e);
        } finally {
            running.set(false);
        }
    }

    public void schedule() {
        scheduler.runTimer(0, INTERVAL_TICKS, this);
    }
}
