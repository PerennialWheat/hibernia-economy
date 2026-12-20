package io.paradaux.treasury.event;

import io.paradaux.treasury.api.market.ChestShopSaleRecord;

/**
 * Fired by Treasury immediately after a completed shop trade is recorded
 * ({@code MarketApi.recordSale}). NeoForge port: plain payload class; the
 * platform layer dispatches it through the NeoForge event bus.
 */
public class ChestShopSaleEvent {

    private final ChestShopSaleRecord sale;

    public ChestShopSaleEvent(ChestShopSaleRecord sale) {
        this.sale = sale;
    }

    /** The completed sale (shop owner classification, item, quantity, price, …). */
    public ChestShopSaleRecord getSale() {
        return sale;
    }
}
