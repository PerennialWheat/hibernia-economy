package io.paradaux.treasury.events;

import io.paradaux.treasury.api.market.ChestShopSaleRecord;
import net.neoforged.bus.api.Event;

/** NeoForge bus wrapper carrying a recorded shop sale (Business sale notifications, etc.). */
public class ChestShopSaleBusEvent extends Event {

    private final ChestShopSaleRecord sale;

    public ChestShopSaleBusEvent(ChestShopSaleRecord sale) {
        this.sale = sale;
    }

    public ChestShopSaleRecord getSale() {
        return sale;
    }
}
