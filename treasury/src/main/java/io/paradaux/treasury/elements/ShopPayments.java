package io.paradaux.treasury.elements;

import com.google.inject.Inject;
import io.paradaux.treasury.api.market.ChestShopSaleRecord;
import io.paradaux.treasury.internal.api.MarketApiImpl;
import io.paradaux.treasury.internal.api.TaxApiImpl;
import io.paradaux.treasury.model.tax.TaxCollection;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.mappers.AccountMapper;
import io.paradaux.treasury.mappers.LedgerMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.mybatis.guice.transactional.Transactional;

/** MyBatis joins the nested ledger call to this transaction. Never publish events inside it. */
public class ShopPayments {
    private final TaxApiImpl taxes;
    private final AccountMapper accounts;
    private final LedgerMapper transactions;
    private final LedgerService ledger;
    private final ChestShopMarketMapper market;

    @Inject
    public ShopPayments(LedgerService ledger, ChestShopMarketMapper market,
                        AccountMapper accounts, LedgerMapper transactions, TaxApiImpl taxes) {
        this.taxes = taxes;
        this.transactions = transactions;
        this.accounts = accounts;
        this.ledger = ledger;
        this.market = market;
    }

    /** Keep the namespace check and onboarding on one session per wallet.
     * The caller has already fenced redirects on the ordered market worker. */
    @Transactional
    public int personalWallet(UUID owner) {
        if (accounts.hasGovernmentNameCollision(owner)) return -1;
        var account = ledger.resolveOrCreatePersonal(owner);
        return account.isArchived() ? -1 : account.getAccountId();
    }

    record Balances(BigDecimal sender, BigDecimal recipient, long transactionId) {}

    boolean committed(byte[] key) {
        return transactions.findByDedupKeyLocking(key) != null;
    }

    /** Read both trigger-updated balances while the postings still hold the row locks. */
    @Transactional
    public void transfer(TransferRequest request, Consumer<Balances> capture) {
        var transfer = ledger.transferChecked(request);
        if (!transfer.created()) throw new IllegalStateException("Duplicate transfer");
        var rows = accounts.readBalances(List.of(request.fromAccountId(), request.toAccountId()));
        if (rows.size() != 2) throw new IllegalStateException("Missing transfer balance");
        var first = rows.get(0);
        var second = rows.get(1);
        capture.accept(first.getAccountId() == request.fromAccountId()
                ? new Balances(first.getBalance(), second.getBalance(), transfer.txnId())
                : new Balances(second.getBalance(), first.getBalance(), transfer.txnId()));
    }

    record Settlement(long transaction, BigDecimal tax, Runnable afterCommit) {}

    @Transactional
    public Settlement payReserved(UUID trade, TransferRequest payment, ChestShopSaleRecord sale,
                                  TaxCollection tax, java.util.function.BooleanSupplier reserve) {
        if (payment.amount().compareTo(sale.totalPrice()) != 0) throw new IllegalArgumentException("Price mismatch");
        var parameters = MarketApiImpl.saleParameters(sale);
        var transfer = ledger.transferChecked(payment);
        // A duplicate payment cannot authorize a second inventory delivery.
        if (!transfer.created()) throw new IllegalStateException("Already settled " + trade);
        // Resolve the tax destination before opening this transaction. Both postings
        // and the receipt must succeed before touching the player's inventory.
        if (tax != null && tax.sourceAccountId() != payment.toAccountId()) {
            throw new IllegalArgumentException("Tax source must be the seller");
        }
        BigDecimal charged = tax == null ? BigDecimal.ZERO : tax.amount();
        Runnable notice = tax == null ? () -> {} : taxes.stageShopTax(tax);
        parameters.put("taxAmount", charged);
        parameters.put("tradeId", trade);
        parameters.put("txnId", transfer.txnId());
        market.insertSale(parameters);
        if (!reserve.getAsBoolean()) throw new IllegalStateException("Inventory reservation declined " + trade);
        return new Settlement(transfer.txnId(), charged, notice);
    }
}
