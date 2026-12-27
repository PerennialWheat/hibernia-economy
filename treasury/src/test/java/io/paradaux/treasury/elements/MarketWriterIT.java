package io.paradaux.treasury.elements;

import io.paradaux.treasury.api.market.ChestShopSaleRecord;
import io.paradaux.treasury.internal.api.MarketApiImpl;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.mappers.ChestShopMarketMapper.StockWrite;
import io.paradaux.treasury.testsupport.IntegrationTestBase;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.model.tax.TaxCollection;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.utils.Idempotency;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class MarketWriterIT extends IntegrationTestBase {
    @Test
    void paidSaleAndLedgerCommitTogetherAndRecoveryOnlyCompletesTheReceipt(@TempDir Path folder) throws Exception {
        var ledger = injector.getInstance(LedgerService.class);
        var accounts = injector.getInstance(AccountService.class);
        var payments = injector.getInstance(ShopPayments.class);
        var mapper = injector.getInstance(ChestShopMarketMapper.class);
        ledger.bootstrapGovernmentAccounts();
        UUID buyer = UUID.randomUUID();
        UUID trade = UUID.randomUUID();
        int from = ledger.resolveOrCreatePersonal(buyer).getAccountId();
        int to = ledger.resolveOrCreatePersonal(UUID.randomUUID()).getAccountId();
        int faucet = accounts.getGovernmentAccountByName("starting-balances").getAccountId();
        ledger.transfer(new TransferRequest(faucet, from, BigDecimal.valueOf(50), "fund", buyer, null, "test", null));
        var request = new TransferRequest(from, to, BigDecimal.TEN, "buy", buyer, null,
                "ChestShop", Idempotency.sha256("chestshop:settle:" + trade));
        var draft = diamond(null, buyer, BigDecimal.ZERO, null);
        var before = accounts.getBalanceReadOnly(from);
        var other = accounts.getBalanceReadOnly(to);
        assertThatThrownBy(() -> payments.payReserved(trade, request, draft, null, () -> false))
                .isInstanceOf(RuntimeException.class);
        assertThat(mapper.saleRecorded(trade)).isFalse();
        assertThat(accounts.getBalanceReadOnly(from)).isEqualByComparingTo(before);
        assertThat(accounts.getBalanceReadOnly(to)).isEqualByComparingTo(other);
        assertThat(mapper.settlementEvidence(trade, request.dedupKey(), Idempotency.sha256("chestshop:tax:" + trade))).isZero();
        long txn = payments.payReserved(trade, request, draft, null, () -> true).transaction();
        assertThat(mapper.settlementEvidence(trade, request.dedupKey(), Idempotency.sha256("chestshop:tax:" + trade))).isEqualTo(2);
        assertThat(mapper.saleRecorded(trade)).isTrue();
        assertThatThrownBy(() -> payments.payReserved(trade, request, draft, null, () -> true).transaction()).isInstanceOf(RuntimeException.class);
        // Force a real duplicate-key failure AFTER posting a different ledger transfer.
        var another = new TransferRequest(from, to, BigDecimal.TEN, "buy", buyer, null, "ChestShop", null);
        assertThatThrownBy(() -> payments.payReserved(trade, another, draft, null, () -> true).transaction()).isInstanceOf(RuntimeException.class);
        assertThat(accounts.getBalanceReadOnly(from)).isEqualByComparingTo(before.subtract(BigDecimal.TEN));
        assertThat(accounts.getBalanceReadOnly(to)).isEqualByComparingTo(other.add(BigDecimal.TEN));

        var receipt = diamond(txn, buyer, BigDecimal.ZERO, 9);
        new MarketWriter(mapper, folder).enqueue(new MarketWriter.Sale(trade, 123, receipt, true));
        var replay = new MarketWriter(mapper, folder);
        replay.restore();
        replay.flush();
        assertThat(folder.resolve(trade + ".json")).doesNotExist();
        var duplicate = new MarketWriter(mapper, folder);
        duplicate.enqueue(new MarketWriter.Sale(trade, 123, receipt, true));
        var recovered = new MarketWriter(mapper, folder);
        recovered.restore();
        recovered.flush();
        try (var bus = mockStatic(MarketApiImpl.class, CALLS_REAL_METHODS)) {
            recovered.dispatch();
            bus.verify(() -> MarketApiImpl.dispatchSaleEvent(any()), never());
        }
        assertThat(folder.resolve(trade + ".json")).doesNotExist();
        try (var connection = dataSource.getConnection();
             var query = connection.prepareStatement("SELECT tax_amount, shop_stock FROM chestshop_sale WHERE txn_id=?")) {
            query.setLong(1, txn);
            try (var rows = query.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getBigDecimal(1)).isEqualByComparingTo("0");
                assertThat(rows.getInt(2)).isEqualTo(9);
                assertThat(rows.next()).isFalse();
            }
        }
    }

    @Test
    void taxAndPrincipalAreAtomicEvenBeforeTheInventoryReceipt(@TempDir Path folder) throws Exception {
        var ledger = injector.getInstance(LedgerService.class);
        var accounts = injector.getInstance(AccountService.class);
        var payments = injector.getInstance(ShopPayments.class);
        var mapper = injector.getInstance(ChestShopMarketMapper.class);
        ledger.bootstrapGovernmentAccounts();
        UUID buyer = UUID.randomUUID();
        UUID trade = UUID.randomUUID();
        int from = ledger.resolveOrCreatePersonal(buyer).getAccountId();
        UUID seller = UUID.randomUUID();
        int to = ledger.resolveOrCreatePersonal(seller).getAccountId();
        int faucet = accounts.getGovernmentAccountByName("starting-balances").getAccountId();
        ledger.transfer(new TransferRequest(faucet, from, BigDecimal.valueOf(50), "fund", buyer, null, "test", null));
        var request = new TransferRequest(from, to, BigDecimal.TEN, "buy", buyer, null,
                "ChestShop", Idempotency.sha256("chestshop:settle:" + trade));
        var draft = diamond(null, buyer, BigDecimal.ZERO, null);
        var before = accounts.getBalanceReadOnly(from);
        var other = accounts.getBalanceReadOnly(to);
        var treasuryBefore = accounts.getBalanceReadOnly(faucet);
        var charge = new BigDecimal("0.50");
        var key = Idempotency.sha256("chestshop:tax:" + trade);
        var tax = TaxCollection.toAccount(to, faucet, charge, "chestshop-sales-tax",
                "test tax", seller, "ChestShop", key);
        var invalid = TaxCollection.toAccount(to, Integer.MAX_VALUE, charge, "chestshop-sales-tax",
                "missing account", seller, "ChestShop", key);
        var touched = new java.util.concurrent.atomic.AtomicBoolean();
        assertThatThrownBy(() -> payments.payReserved(trade, request, draft, invalid,
                () -> touched.compareAndSet(false, true))).isInstanceOf(RuntimeException.class);
        assertThat(touched.get()).isFalse();
        assertThat(accounts.getBalanceReadOnly(from)).isEqualByComparingTo(before);
        assertThat(mapper.saleRecorded(trade)).isFalse();

        assertThatThrownBy(() -> payments.payReserved(trade, request, draft, tax, () -> false))
                .isInstanceOf(RuntimeException.class);
        assertThat(accounts.getBalanceReadOnly(from)).isEqualByComparingTo(before);
        assertThat(accounts.getBalanceReadOnly(to)).isEqualByComparingTo(other);
        assertThat(accounts.getBalanceReadOnly(faucet)).isEqualByComparingTo(treasuryBefore);
        assertThat(mapper.saleRecorded(trade)).isFalse();
        assertThat(payments.committed(key)).isFalse();

        var settled = payments.payReserved(trade, request, draft, tax, () -> true);
        assertThat(settled.tax()).isEqualByComparingTo(charge);
        assertThat(mapper.receiptMatches(trade, settled.transaction(), charge, null)).isTrue();
        assertThat(payments.committed(key)).isTrue();
        assertThatThrownBy(() -> payments.payReserved(trade, request, draft, tax,
                () -> touched.compareAndSet(false, true))).isInstanceOf(RuntimeException.class);
        assertThat(touched.get()).isFalse();
        assertThat(accounts.getBalanceReadOnly(from)).isEqualByComparingTo(before.subtract(BigDecimal.TEN));
        assertThat(accounts.getBalanceReadOnly(to)).isEqualByComparingTo(other.add(new BigDecimal("9.50")));
        assertThat(accounts.getBalanceReadOnly(faucet)).isEqualByComparingTo(treasuryBefore.add(charge));
        assertThat(mapper.settlementEvidence(trade, request.dedupKey(), key)).isEqualTo(2);
        assertThat(mapper.settlementEvidence(trade, key, request.dedupKey())).isEqualTo(1);
        assertThat(mapper.completeSale(trade, settled.transaction(), BigDecimal.ZERO, 11)).isZero();
        assertThat(mapper.receiptMatches(trade, settled.transaction(), charge, null)).isTrue();

        // Simulate a pre-7C interruption between tax collection and updating the sale.
        try (var connection = dataSource.getConnection();
             var query = connection.prepareStatement("UPDATE chestshop_sale SET tax_amount=0 WHERE txn_id=?")) {
            query.setLong(1, settled.transaction());
            assertThat(query.executeUpdate()).isEqualTo(1);
        }
        assertThat(mapper.settlementEvidence(trade, request.dedupKey(), key)).isEqualTo(1);
        assertThat(mapper.restoreLegacyTax(trade, settled.transaction(), BigDecimal.ONE, 11, key)).isZero();
        var receipt = diamond(settled.transaction(), buyer, charge, 11);
        new MarketWriter(mapper, folder).enqueue(new MarketWriter.Sale(trade, 123, receipt, true));
        var restored = new MarketWriter(mapper, folder);
        restored.restore();
        restored.flush();
        assertThat(mapper.receiptMatches(trade, settled.transaction(), charge, 11)).isTrue();
        assertThat(mapper.settlementEvidence(trade, request.dedupKey(), key)).isEqualTo(2);
        assertThat(accounts.getBalanceReadOnly(faucet)).isEqualByComparingTo(treasuryBefore.add(charge));
    }

    private static ChestShopSaleRecord diamond(Long txn, UUID buyer, BigDecimal tax, Integer stock) {
        return new ChestShopSaleRecord(txn, "BUY", buyer, null, null, null, null, true,
                "DIAMOND", "diamond", "Diamond", false, null, 1, BigDecimal.TEN, BigDecimal.TEN,
                tax, "world", 1, 2, 3, stock);
    }

    @Test
    void retryAfterOutageAndReplayAfterCommitOnlyInsertOnce(@TempDir Path folder) throws Exception {
        var unavailable = mock(ChestShopMarketMapper.class);
        doThrow(new IllegalStateException("offline")).when(unavailable).insertSale(anyMap());
        var failed = new MarketWriter(unavailable, folder);
        var id = UUID.randomUUID();
        var sale = new MarketWriter.Sale(id, System.currentTimeMillis(), new ChestShopSaleRecord(
                null, "BUY", UUID.randomUUID(), null, null, null, null, true,
                "DIAMOND", "diamond", "Diamond", false, null, 1, BigDecimal.TEN, BigDecimal.TEN,
                BigDecimal.ZERO, "world", 1, 2, 3, 5));
        failed.enqueue(sale);
        failed.flush();
        var file = folder.resolve(id + ".json");
        assertThat(file).exists();
        var mapper = injector.getInstance(ChestShopMarketMapper.class);
        var restarted = new MarketWriter(mapper, folder);
        restarted.restore();
        try (var bus = mockStatic(MarketApiImpl.class, CALLS_REAL_METHODS)) {
            restarted.flush();
            assertThat(file).doesNotExist();
            assertThat(mapper.saleRecorded(id)).isTrue();
            restarted.enqueue(sale);
            restarted.flush();
            assertThat(file).doesNotExist();
            bus.verify(() -> MarketApiImpl.dispatchSaleEvent(any()), never());
            restarted.dispatch();
            bus.verify(() -> MarketApiImpl.dispatchSaleEvent(any()));
        }
        try (var c = dataSource.getConnection(); var stmt = c.createStatement();
                var rs = stmt.executeQuery("SELECT COUNT(*) FROM chestshop_sale WHERE elements_trade_id IS NOT NULL")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(1);
        }
    }

    @Test
    void batchCoalescesUpdatesAndIgnoresDisabledAndReplacedOffers(@TempDir Path directory) throws Exception {
        var writer = new MarketWriter(injector.getInstance(ChestShopMarketMapper.class), directory);
        try (var c = dataSource.getConnection(); var stmt = c.createStatement()) {
            for (int x = 1; x <= 4; x++) {
                var token = UUID.randomUUID();
                stmt.executeUpdate("""
                        INSERT INTO chestshop_shop
                          (world, sign_x, sign_y, sign_z, is_admin_shop, material, item_key, item_name,
                           item_custom, buy_price, batch_qty, current_stock, active, visible, hologram, stock_token)
                        VALUES ('world', %d, 64, 0, 0, 'STONE', 'STONE', 'Stone', 0, 1, 1, 4, %d, 1, 1, UNHEX('%s'))
                        """.formatted(x, x == 3 ? 0 : 1, token.toString().replace("-", "")));
                if (x == 4) token = UUID.randomUUID();
                writer.queue(new StockWrite(token, 99, 100));
                writer.queue(new StockWrite(token, x == 2 ? null : 7, x == 2 ? 5 : null));
            }
            // A linked admin listing may have unlimited stock but a measured buyback limit.
            stmt.executeUpdate("UPDATE chestshop_shop SET is_admin_shop=1 WHERE sign_z=0 AND sign_x=2");
            writer.flushStock();
            try (var rs = stmt.executeQuery("SELECT current_stock, estimated_capacity, stock_at FROM chestshop_shop WHERE sign_z=0 ORDER BY sign_x")) {
                for (Integer expected : new Integer[] {7, null, 4, 4}) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getObject(1, Integer.class)).isEqualTo(expected);
                    if (expected == null) {
                        assertThat(rs.getInt(2)).isEqualTo(5);
                        assertThat(rs.getTimestamp(3)).isNotNull();
                    }
                }
            }
        }
    }
}
