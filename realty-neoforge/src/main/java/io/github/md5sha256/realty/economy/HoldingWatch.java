package io.github.md5sha256.realty.economy;

import io.github.md5sha256.realty.api.RealtyBackend;
import org.jetbrains.annotations.NotNull;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Watches the holding account on each sweep. While it cannot be used nobody can pay an instalment,
 * so payment deadlines are paused and no buyer is expired by an outage they could not pay through.
 */
public final class HoldingWatch {

    private final HoldingAccount holding;
    private final RealtyBackend backend;
    private final Logger logger;
    private volatile boolean wasUsable = true;

    public HoldingWatch(@NotNull HoldingAccount holding, @NotNull RealtyBackend backend, @NotNull Logger logger) {
        this.holding = holding;
        this.backend = backend;
        this.logger = logger;
    }

    public @NotNull HoldingAccount.Status check() {
        HoldingAccount.Status status = this.holding.usable();
        switch (status) {
            case HoldingAccount.Unusable unusable -> {
                if (this.wasUsable) {
                    this.logger.severe("Realty's holding account cannot be used: " + unusable.reason()
                            + ". Until it is fixed, payment deadlines are paused, buyers cannot pay, auctions"
                            + " do not move to payment and offers cannot be accepted.");
                }
                pauseDeadlines();
            }
            case HoldingAccount.Usable ignored -> {
                if (!this.wasUsable) {
                    this.logger.info("Realty's holding account can be used again; payment deadlines run again"
                            + " from where they were paused.");
                }
            }
        }
        this.wasUsable = status instanceof HoldingAccount.Usable;
        return status;
    }

    private void pauseDeadlines() {
        try {
            this.backend.pausePaymentDeadlines();
        } catch (RuntimeException ex) {
            this.logger.log(Level.WARNING, "Could not pause payment deadlines; tried again on the next run", ex);
        }
    }
}
