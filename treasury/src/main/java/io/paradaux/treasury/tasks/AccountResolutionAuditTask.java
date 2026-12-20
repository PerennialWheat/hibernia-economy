package io.paradaux.treasury.tasks;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.services.AccountResolutionAuditService;
import lombok.extern.slf4j.Slf4j;

/** Startup + daily warning also surfaces collisions introduced by player renames. */
@Slf4j
public class AccountResolutionAuditTask {

    private static final long PERIOD_TICKS = 24L * 60L * 60L * 20L;

    private final AccountResolutionAuditService audit;

    public AccountResolutionAuditTask(AccountResolutionAuditService audit) {
        this.audit = audit;
    }

    public void schedule(HiberniaScheduler scheduler) {
        scheduler.runTimer(1L, PERIOD_TICKS, this::run);
    }

    public void run() {
        try {
            var collisions = audit.findCollisions();
            log.info("Account-resolution audit: {} active player/government collision(s)", collisions.size());
            for (var collision : collisions) {
                log.warn(
                        "Account-resolution collision: name={}, governmentId={}, playerUuid={}, personalId={}, redirectId={}. Review wiki/account-resolution-audit.md; no funds moved.",
                        collision.getGovernmentName(),
                        collision.getGovernmentId(),
                        collision.getPlayerUuid(),
                        collision.getPersonalId(),
                        collision.getRedirectId());
            }
        } catch (RuntimeException failure) {
            log.error("Account-resolution audit failed; collision status is unknown (will retry tomorrow)", failure);
        }
    }
}
