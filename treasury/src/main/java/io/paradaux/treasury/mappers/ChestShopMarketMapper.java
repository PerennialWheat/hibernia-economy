package io.paradaux.treasury.mappers;

import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * Writes the ChestShop sales tracker + live shop registry (V6:
 * {@code chestshop_sale}, {@code chestshop_shop}). Called by {@code MarketApiImpl}
 * on behalf of ChestShop-3. Insert/upsert take a pre-built parameter map (UUID
 * values bind via the global {@code UuidBinaryTypeHandler}); jdbcType is pinned
 * on nullable columns so NULLs bind cleanly.
 */
@Mapper
public interface ChestShopMarketMapper {

    @Insert("""
            INSERT INTO chestshop_sale
              (txn_id, direction, customer_uuid_bin, shop_account_id, shop_account_type,
               shop_firm_id, shop_owner_uuid_bin, is_admin_shop, material, item_key, item_name,
               item_custom, item_data, quantity, unit_price, total_price, tax_amount,
               world, sign_x, sign_y, sign_z, shop_stock, elements_trade_id, occurred_at)
            VALUES
              (#{txnId,jdbcType=BIGINT}, #{direction}, #{customerUuid}, #{shopAccountId,jdbcType=INTEGER},
               #{shopAccountType,jdbcType=VARCHAR}, #{shopFirmId,jdbcType=INTEGER},
               #{shopOwnerUuid,jdbcType=BINARY}, #{adminShop}, #{material}, #{itemKey}, #{itemName},
               #{itemCustom}, #{itemData,jdbcType=LONGVARCHAR}, #{quantity}, #{unitPrice}, #{totalPrice},
               #{taxAmount}, #{world,jdbcType=VARCHAR}, #{signX,jdbcType=INTEGER}, #{signY,jdbcType=INTEGER},
               #{signZ,jdbcType=INTEGER}, #{shopStock,jdbcType=INTEGER},
               #{tradeId,jdbcType=BINARY}, COALESCE(#{occurredAt,jdbcType=TIMESTAMP}, CURRENT_TIMESTAMP))
            """)
    void insertSale(Map<String, Object> p);

    @Update("""
            UPDATE chestshop_sale SET shop_stock = #{stock,jdbcType=INTEGER}
            WHERE elements_trade_id = #{trade} AND txn_id = #{txn} AND tax_amount = #{tax}
              AND NOT (shop_stock <=> #{stock,jdbcType=INTEGER})
            """)
    int completeSale(@Param("trade") UUID trade, @Param("txn") long txn,
                     @Param("tax") java.math.BigDecimal tax, @Param("stock") Integer stock);

    @org.apache.ibatis.annotations.Select("""
            SELECT EXISTS(SELECT 1 FROM chestshop_sale WHERE elements_trade_id = #{trade} AND txn_id = #{txn}
                AND tax_amount = #{tax} AND shop_stock <=> #{stock,jdbcType=INTEGER})
            """)
    boolean receiptMatches(@Param("trade") UUID trade, @Param("txn") long txn,
                           @Param("tax") java.math.BigDecimal tax, @Param("stock") Integer stock);

    @org.apache.ibatis.annotations.Select("SELECT EXISTS(SELECT 1 FROM chestshop_sale WHERE elements_trade_id = #{id})")
    boolean saleRecorded(@Param("id") UUID id);

    // Pre-7C journals could carry a tax that had committed after the sale. Only
    // restore missing metadata if the corresponding ledger credit proves the amount.
    @Update("""
            UPDATE chestshop_sale s
              JOIN ledger_txns t ON t.client_dedup_key = #{taxKey}
              JOIN ledger_postings credit ON credit.txn_id = t.txn_id AND credit.amount = #{tax}
            SET s.tax_amount = credit.amount, s.shop_stock = #{stock,jdbcType=INTEGER}
            WHERE s.elements_trade_id = #{trade} AND s.txn_id = #{txn}
              AND s.tax_amount = 0 AND credit.amount > 0
            """)
    int restoreLegacyTax(@Param("trade") UUID trade, @Param("txn") long txn,
                         @Param("tax") java.math.BigDecimal tax, @Param("stock") Integer stock,
                         @Param("taxKey") byte[] taxKey);

    // A locking read waits for an in-flight commit. Two unrelated rows do not
    // establish payment, and a lone tax posting is never proof of an unpaid trade.
    @org.apache.ibatis.annotations.Select("""
            SELECT CASE
              WHEN p.txn_id IS NULL AND s.elements_trade_id IS NULL AND t.txn_id IS NULL THEN 0
              WHEN p.txn_id = s.txn_id AND seller.amount = s.total_price
                AND ((t.txn_id IS NULL AND s.tax_amount = 0)
                     OR (s.tax_amount > 0 AND debit.amount = -s.tax_amount)) THEN 2
              ELSE 1 END
            FROM (SELECT 1 AS anchor) a
            LEFT JOIN ledger_txns p ON p.client_dedup_key = #{key}
            LEFT JOIN chestshop_sale s ON s.elements_trade_id = #{id}
            LEFT JOIN ledger_postings seller ON seller.txn_id = p.txn_id AND seller.amount > 0
            LEFT JOIN ledger_txns t ON t.client_dedup_key = #{taxKey}
            LEFT JOIN ledger_postings debit ON debit.txn_id = t.txn_id AND debit.account_id = seller.account_id
            LOCK IN SHARE MODE
            """)
    int settlementEvidence(@Param("id") UUID id, @Param("key") byte[] key, @Param("taxKey") byte[] taxKey);

    record StockWrite(UUID token, Integer stock, Integer capacity) {}

    @Update("""
            <script>
            UPDATE chestshop_shop s JOIN (
              <foreach collection="rows" item="r" separator=" UNION ALL ">
                SELECT CAST(#{r.token} AS BINARY(16)) token,
                       CAST(#{r.stock,jdbcType=INTEGER} AS SIGNED) qty,
                       CAST(#{r.capacity,jdbcType=INTEGER} AS SIGNED) room
              </foreach>
            ) changeset ON s.stock_token = changeset.token
            SET s.current_stock = changeset.qty, s.estimated_capacity = changeset.room,
                s.stock_at = IF(changeset.qty IS NULL AND (s.is_admin_shop = 0 OR changeset.room IS NULL), NULL, NOW()), s.last_seen = NOW()
            WHERE s.active = 1
            </script>
            """)
    int writeStock(@Param("rows") java.util.List<StockWrite> rows);

    // visible/hologram are owner-controlled (set via the toggle writes below) and so
    // are deliberately NOT in the column list — a create/restock/price upsert must not
    // reset an owner's choices. On INSERT they take the schema DEFAULT 1; on UPDATE the
    // ON DUPLICATE KEY clause leaves them untouched for a live shop.
    //
    // A revived tombstone or an explicitly different world UUID denotes a new shop,
    // which must not inherit the previous shop/world generation's flags, so
    // they go back to the default. MariaDB applies the assignments left to right and a
    // bare column name reads the row's current value — so both resets must stay ABOVE
    // `world_uuid` and `active = 1`, while both still hold their pre-update values.
    @Insert("""
            INSERT INTO chestshop_shop
              (world, world_uuid, sign_x, sign_y, sign_z, is_admin_shop, shop_account_id, shop_account_type,
               shop_firm_id, shop_owner_uuid_bin, material, item_key, item_name, item_custom, item_data,
               buy_price, sell_price, batch_qty, current_stock, estimated_capacity, stock_at, active, stock_token)
            VALUES
              (#{world}, #{worldUuid,jdbcType=BINARY}, #{signX}, #{signY}, #{signZ}, #{adminShop},
               #{shopAccountId,jdbcType=INTEGER}, #{shopAccountType,jdbcType=VARCHAR}, #{shopFirmId,jdbcType=INTEGER},
               #{shopOwnerUuid,jdbcType=BINARY}, #{material}, #{itemKey}, #{itemName}, #{itemCustom},
               #{itemData,jdbcType=LONGVARCHAR}, #{buyPrice,jdbcType=DECIMAL}, #{sellPrice,jdbcType=DECIMAL},
               #{batchQty}, #{currentStock,jdbcType=INTEGER}, #{estimatedCapacity,jdbcType=INTEGER},
               CASE WHEN #{currentStock,jdbcType=INTEGER} IS NULL
                         AND (#{adminShop} = 0 OR #{estimatedCapacity,jdbcType=INTEGER} IS NULL)
                    THEN NULL ELSE NOW() END, 1, #{stockToken,jdbcType=BINARY})
            ON DUPLICATE KEY UPDATE
               visible = IF(active = 0 OR (world_uuid IS NOT NULL AND VALUES(world_uuid) IS NOT NULL
                   AND world_uuid <> VALUES(world_uuid)), 1, visible),
               hologram = IF(active = 0 OR (world_uuid IS NOT NULL AND VALUES(world_uuid) IS NOT NULL
                   AND world_uuid <> VALUES(world_uuid)), 1, hologram),
               world_uuid = COALESCE(VALUES(world_uuid), world_uuid),
               is_admin_shop = VALUES(is_admin_shop),
               shop_account_id = VALUES(shop_account_id),
               shop_account_type = VALUES(shop_account_type),
               shop_firm_id = VALUES(shop_firm_id),
               shop_owner_uuid_bin = VALUES(shop_owner_uuid_bin),
               material = VALUES(material), item_key = VALUES(item_key), item_name = VALUES(item_name),
               item_custom = VALUES(item_custom), item_data = VALUES(item_data),
               buy_price = VALUES(buy_price), sell_price = VALUES(sell_price), batch_qty = VALUES(batch_qty),
               current_stock = VALUES(current_stock), estimated_capacity = VALUES(estimated_capacity),
               stock_at = VALUES(stock_at), stock_token = VALUES(stock_token),
               last_seen = NOW(),
               active = 1
            """)
    void upsertShop(Map<String, Object> p);

    // A backfill must never overwrite a newer live row or revive a tombstone.
    // Do not use INSERT IGNORE: malformed data / FK errors must reach the importer.
    @Insert("""
            INSERT INTO chestshop_shop
              (world, world_uuid, sign_x, sign_y, sign_z, is_admin_shop, shop_account_id, shop_account_type,
               shop_firm_id, shop_owner_uuid_bin, material, item_key, item_name, item_custom, item_data,
               buy_price, sell_price, batch_qty, current_stock, estimated_capacity, stock_at, last_seen, visible, hologram, active)
            VALUES
              (#{world}, #{worldUuid,jdbcType=BINARY}, #{signX}, #{signY}, #{signZ}, #{adminShop},
               #{shopAccountId,jdbcType=INTEGER}, #{shopAccountType,jdbcType=VARCHAR}, #{shopFirmId,jdbcType=INTEGER},
               #{shopOwnerUuid,jdbcType=BINARY}, #{material}, #{itemKey}, #{itemName}, #{itemCustom},
               #{itemData,jdbcType=LONGVARCHAR}, #{buyPrice,jdbcType=DECIMAL}, #{sellPrice,jdbcType=DECIMAL},
               #{batchQty}, #{currentStock,jdbcType=INTEGER}, #{estimatedCapacity,jdbcType=INTEGER},
               CASE WHEN #{currentStock,jdbcType=INTEGER} IS NULL THEN NULL ELSE #{observedAt,jdbcType=TIMESTAMP} END,
               COALESCE(#{observedAt,jdbcType=TIMESTAMP}, NOW()), #{visible}, #{hologram}, 1)
            ON DUPLICATE KEY UPDATE shop_id = shop_id
            """)
    void importShop(Map<String, Object> p);

    @Update("""
            UPDATE chestshop_shop SET active = 0
             WHERE world = #{world} AND sign_x = #{x} AND sign_y = #{y} AND sign_z = #{z}
            """)
    void deactivateShop(@Param("world") String world, @Param("x") int x, @Param("y") int y, @Param("z") int z);

    @Update("""
            UPDATE chestshop_shop SET active = 0
            WHERE active = 1 AND world_uuid = #{pos.worldUuid} AND world = #{pos.world}
              AND sign_x = #{pos.signX} AND sign_y = #{pos.signY} AND sign_z = #{pos.signZ}
              AND (#{includeServer} OR shop_owner_uuid_bin IS NOT NULL)
            """)
    void retireMissingOffers(@Param("pos") io.paradaux.treasury.api.market.ShopLocation pos,
                             @Param("includeServer") boolean includeServer);

    @Update("""
            UPDATE chestshop_shop
               SET current_stock = #{stock,jdbcType=INTEGER},
                   estimated_capacity = #{capacity,jdbcType=INTEGER},
                   stock_at = CASE WHEN #{stock,jdbcType=INTEGER} IS NULL
                                    AND (is_admin_shop = 0 OR #{capacity,jdbcType=INTEGER} IS NULL)
                                   THEN NULL ELSE NOW() END,
                   last_seen = NOW()
             WHERE world = #{world} AND sign_x = #{x} AND sign_y = #{y} AND sign_z = #{z}
               AND NOT (current_stock <=> #{stock,jdbcType=INTEGER}
                        AND estimated_capacity <=> #{capacity,jdbcType=INTEGER})
            """)
    void updateShopStock(
            @Param("world") String world,
            @Param("x") int x,
            @Param("y") int y,
            @Param("z") int z,
            @Param("stock") Integer stock,
            @Param("capacity") Integer capacity);

    @Update("""
            UPDATE chestshop_shop SET active = 0
             WHERE world = #{world} AND sign_x = #{x} AND sign_y = #{y} AND sign_z = #{z} AND item_key = #{itemKey}
            """)
    void deactivateShopOffer(
            @Param("world") String world,
            @Param("x") int x,
            @Param("y") int y,
            @Param("z") int z,
            @Param("itemKey") String itemKey);

    @Update("""
            UPDATE chestshop_shop
               SET current_stock = #{stock,jdbcType=INTEGER},
                   estimated_capacity = #{capacity,jdbcType=INTEGER},
                   stock_at = CASE WHEN #{stock,jdbcType=INTEGER} IS NULL
                                    AND (is_admin_shop = 0 OR #{capacity,jdbcType=INTEGER} IS NULL)
                                   THEN NULL ELSE NOW() END,
                   last_seen = NOW()
             WHERE world = #{world} AND sign_x = #{x} AND sign_y = #{y} AND sign_z = #{z} AND item_key = #{itemKey}
               AND NOT (current_stock <=> #{stock,jdbcType=INTEGER}
                        AND estimated_capacity <=> #{capacity,jdbcType=INTEGER})
            """)
    void updateShopOfferStock(
            @Param("world") String world,
            @Param("x") int x,
            @Param("y") int y,
            @Param("z") int z,
            @Param("itemKey") String itemKey,
            @Param("stock") Integer stock,
            @Param("capacity") Integer capacity);

    // Elements publishes both flags together for every offer at the physical position.
    @Update("""
            UPDATE chestshop_shop SET visible = #{visible}, hologram = #{hologram}
             WHERE world = #{world} AND sign_x = #{x} AND sign_y = #{y} AND sign_z = #{z}
               AND (visible <> #{visible} OR hologram <> #{hologram})
            """)
    void setElementsShopFlags(
            @Param("world") String world,
            @Param("x") int x,
            @Param("y") int y,
            @Param("z") int z,
            @Param("visible") boolean visible,
            @Param("hologram") boolean hologram);

    @Update("""
            UPDATE chestshop_shop SET visible = #{visible}
             WHERE world = #{world} AND sign_x = #{x} AND sign_y = #{y} AND sign_z = #{z}
               AND visible <> #{visible}
            """)
    void setShopVisibility(
            @Param("world") String world,
            @Param("x") int x,
            @Param("y") int y,
            @Param("z") int z,
            @Param("visible") boolean visible);

    @Update("""
            UPDATE chestshop_shop SET hologram = #{hologram}
             WHERE world = #{world} AND sign_x = #{x} AND sign_y = #{y} AND sign_z = #{z}
               AND hologram <> #{hologram}
            """)
    void setShopHologram(
            @Param("world") String world,
            @Param("x") int x,
            @Param("y") int y,
            @Param("z") int z,
            @Param("hologram") boolean hologram);

    @Insert("""
            INSERT INTO chestshop_preview_preference (player_uuid_bin, visible)
            VALUES (#{playerUuid,jdbcType=BINARY}, #{visible})
            ON DUPLICATE KEY UPDATE visible = VALUES(visible)
            """)
    void upsertPreviewPreference(@Param("playerUuid") UUID playerUuid, @Param("visible") boolean visible);

    @Insert("""
            INSERT INTO chestshop_preview_preference (player_uuid_bin, visible)
            VALUES (#{playerUuid,jdbcType=BINARY}, #{visible})
            ON DUPLICATE KEY UPDATE player_uuid_bin = player_uuid_bin
            """)
    void importPreviewPreference(@Param("playerUuid") UUID playerUuid, @Param("visible") boolean visible);
}
