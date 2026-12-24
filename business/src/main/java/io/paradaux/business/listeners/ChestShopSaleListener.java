package io.paradaux.business.listeners;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.services.FirmSalesNotificationService;
import io.paradaux.treasury.events.ChestShopSaleBusEvent;
import net.neoforged.bus.api.SubscribeEvent;

/** Buffers Treasury's {@link ChestShopSaleEvent} into the firm sale-notification digest. */
@Singleton
public class ChestShopSaleListener {

    private final FirmSalesNotificationService salesNotifications;

    @Inject
    public ChestShopSaleListener(FirmSalesNotificationService salesNotifications) {
        this.salesNotifications = salesNotifications;
    }

    @SubscribeEvent
    public void onSale(ChestShopSaleBusEvent event) {
        salesNotifications.record(event.getSale());
    }
}
