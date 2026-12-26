package io.paradaux.treasury.elements;

import io.paradaux.treasury.api.market.ChestShopSaleRecord;
import io.paradaux.treasury.internal.api.MarketApiImpl;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.mappers.ChestShopMarketMapper.StockWrite;
import io.paradaux.treasury.testsupport.IntegrationTestBase;
import io.paradaux.treasury.model.economy.TransferRequest;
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
        assertThatThrownBy(() -> payments.payReserved(trade, request, draft, () -> false))
                .isInstanceOf(RuntimeException.class);
        assertThat(mapper.saleRecorded(trade)).isFalse();
        assertThat(accounts.getBalanceReadOnly(from)).isEqualByComparingTo(before);
        assertThat(accounts.getBalanceReadOnly(to)).isEqualByComparingTo(other);
        assertThat(mapper.settlementEvidence(trade, request.dedupKey())).isZero();
        long txn = payments.pay(trade, request, draft);
        assertThat(mapper.settlementEvidence(trade, request.dedupKey())).isEqualTo(2);
        assertThat(mapper.saleRecorded(trade)).isTrue();
        assertThatThrownBy(() -> payments.pay(trade, request, draft)).isInstanceOf(RuntimeException.class);
        // Force a real duplicate-key failure AFTER posting a different ledger transfer.
        var another = new TransferRequest(from, to, BigDecimal.TEN, "buy", buyer, null, "ChestShop", null);
        assertThatThrownBy(() -> payments.pay(trade, another, draft)).isInstanceOf(RuntimeException.class);
        assertThat(accounts.getBalanceReadOnly(from)).isEqualByComparingTo(before.subtract(BigDecimal.TEN));
        assertThat(accounts.getBalanceReadOnly(to)).isEqualByComparingTo(other.add(BigDecimal.TEN));

        var receipt = diamond(txn, buyer, new BigDecimal("0.50"), 9);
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
                assertThat(rows.getBigDecimal(1)).isEqualByComparingTo("0.50");
                assertThat(rows.getInt(2)).isEqualTo(9);
                assertThat(rows.next()).isFalse();
            }
        }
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
                writer.queue(new StockWrite(token, x == 2 ? null : 7, null));
            }
            writer.flushStock();
            try (var rs = stmt.executeQuery("SELECT current_stock FROM chestshop_shop WHERE sign_z=0 ORDER BY sign_x")) {
                for (Integer expected : new Integer[] {7, null, 4, 4}) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getObject(1, Integer.class)).isEqualTo(expected);
                }
            }
        }
    }
}
