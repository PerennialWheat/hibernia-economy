package io.paradaux.treasury.events;

import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.model.tax.TaxCycleType;
import net.neoforged.bus.api.Event;

import java.time.Instant;

/**
 * NeoForge bus event posted by Treasury when a recurring tax cycle begins.
 * Consumers (Realty, Business, …) listen with {@code @SubscribeEvent}, then call
 * {@link TaxApi#collectTax} / {@link TaxApi#collectBatch} for their accounts.
 * Dispatched off the main thread, like the original async Bukkit event.
 */
public class TaxCycleBusEvent extends Event {

    private final TaxCycleType cycleType;
    private final Instant periodStart;
    private final TaxApi taxApi;

    public TaxCycleBusEvent(TaxCycleType cycleType, Instant periodStart, TaxApi taxApi) {
        this.cycleType = cycleType;
        this.periodStart = periodStart;
        this.taxApi = taxApi;
    }

    public TaxCycleType getCycleType() {
        return cycleType;
    }

    public Instant getPeriodStart() {
        return periodStart;
    }

    public TaxApi getTaxApi() {
        return taxApi;
    }
}
