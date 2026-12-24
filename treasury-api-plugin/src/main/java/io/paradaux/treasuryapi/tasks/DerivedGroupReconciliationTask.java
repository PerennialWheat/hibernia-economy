package io.paradaux.treasuryapi.tasks;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasuryapi.TreasuryAPI;
import io.paradaux.treasuryapi.services.DerivedGroupReconciliation;

public class DerivedGroupReconciliationTask implements Runnable {
    private final TreasuryAPI plugin;
    private final DerivedGroupReconciliation reconciliation;

    @Inject
    public DerivedGroupReconciliationTask(TreasuryAPI plugin, DerivedGroupReconciliation reconciliation) {
        this.plugin = plugin;
        this.reconciliation = reconciliation;
    }

    @Override
    public void run() {
        try {
            reconciliation.reconcile();
        } catch (RuntimeException e) {
            plugin.logger().warning("Explorer derived-group reconciliation failed: " + e.getMessage());
        }
    }

    public void schedule(HiberniaScheduler scheduler, long intervalSeconds) {
        long periodTicks = Math.max(20L, Math.min(intervalSeconds, 1800L) * 20L);
        scheduler.runTimer(200L, periodTicks, this);
    }
}
