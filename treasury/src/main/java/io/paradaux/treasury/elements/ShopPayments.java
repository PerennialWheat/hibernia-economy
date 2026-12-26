package io.paradaux.treasury.elements;

import com.google.inject.Inject;
import io.paradaux.treasury.api.market.ChestShopSaleRecord;
import io.paradaux.treasury.internal.api.MarketApiImpl;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.LedgerService;
import java.util.UUID;
import org.mybatis.guice.transactional.Transactional;

/** MyBatis joins the nested ledger call to this transaction. Never publish events inside it. */
public class ShopPayments {
    private final LedgerService ledger;
    private final ChestShopMarketMapper market;

    @Inject
    public ShopPayments(LedgerService ledger, ChestShopMarketMapper market) {
        this.ledger = ledger;
        this.market = market;
    }

    @Transactional
    public long pay(UUID trade, TransferRequest payment, ChestShopSaleRecord sale) {
        if (payment.amount().compareTo(sale.totalPrice()) != 0) throw new IllegalArgumentException("Price mismatch");
        var parameters = MarketApiImpl.saleParameters(sale);
        var transfer = ledger.transferChecked(payment);
        // A duplicate payment cannot authorize a second inventory delivery.
        if (!transfer.created()) throw new IllegalStateException("Already settled " + trade);
        parameters.put("tradeId", trade);
        parameters.put("txnId", transfer.txnId());
        market.insertSale(parameters);
        return transfer.txnId();
    }
}
