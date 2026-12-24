package io.paradaux.business.listeners;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.Business;
import io.paradaux.business.internal.model.config.BalanceTaxConfiguration;
import io.paradaux.business.services.FirmBalanceTaxService;
import io.paradaux.business.services.FirmBalanceTaxService.BalanceTaxCycleResult;
import io.paradaux.treasury.event.TaxCycleEvent;
import io.paradaux.treasury.events.TaxCycleBusEvent;
import io.paradaux.treasury.model.tax.TaxCycleType;
import net.neoforged.bus.api.SubscribeEvent;

import java.util.logging.Logger;

@Singleton
public class FirmBalanceTaxListener {

    private final BalanceTaxConfiguration config;
    private final FirmBalanceTaxService balanceTaxService;
    private final Logger logger;

    @Inject
    public FirmBalanceTaxListener(
            BalanceTaxConfiguration config, FirmBalanceTaxService balanceTaxService, Business plugin) {
        this.config = config;
        this.balanceTaxService = balanceTaxService;
        this.logger = plugin.logger();
    }

    @SubscribeEvent
    public void onTaxCycle(TaxCycleBusEvent event) {
        if (event.getCycleType() != TaxCycleType.WEEKLY) return;
        if (!config.isEnabled()) return;

        BalanceTaxCycleResult result = balanceTaxService.runWeeklyCycle(
                new TaxCycleEvent(event.getCycleType(), event.getPeriodStart(), event.getTaxApi()));
        logger.info("Weekly corporate balance tax cycle: " + result.collected() + " collected, " + result.skipped()
                + " skipped, " + result.failed() + " failed");
    }
}
