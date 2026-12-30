package io.paradaux.treasury.internal.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.paradaux.treasury.api.market.ChestShopShopRecord;
import io.paradaux.treasury.api.market.ShopLocation;
import io.paradaux.treasury.api.market.ShopResult;
import io.paradaux.treasury.api.market.ShopSearchQuery;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.testsupport.IntegrationTestBase;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Regression coverage for Treasury's shop-discovery read side ({@code /find} /
 * hologram / REST queries) against the migrated schema and embedded MariaDB.
 *
 * <p>Complements {@link ShopQueryApiImplIT} with archive rules for BUSINESS and
 * firm-owned shops, admin shops without an owner, multi-offer lifecycle, world
 * isolation, negative/chunk boundary coordinates, custom item keys and fuzzy
 * search behaviour.
 */
class ShopDiscoveryParityIT extends IntegrationTestBase {

    private ShopQueryApiImpl shopQuery;
    private MarketApiImpl market;

    @BeforeEach
    void setUpQuery() throws Exception {
        shopQuery = injector.getInstance(ShopQueryApiImpl.class);
        market = injector.getInstance(MarketApiImpl.class);
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("TRUNCATE TABLE chestshop_shop");
            st.execute("TRUNCATE TABLE chestshop_preview_preference");
        }
    }

    // ---- archived owners -------------------------------------------------------

    @Test
    void elementsFlagsCoverEveryOfferOnlyAtThePublishedPosition() throws Exception {
        insertShop("world", 1, 64, 1, "DIAMOND", false, null, null, null, null, 1, 1);
        insertShop("world", 1, 64, 1, "EMERALD", false, null, null, null, null, 1, 1);
        insertShop("world", 2, 64, 1, "DIAMOND", false, null, null, null, null, 1, 1);
        var mapper = injector.getInstance(ChestShopMarketMapper.class);
        for (boolean visible : List.of(false, true)) {
            for (boolean hologram : List.of(false, true)) {
                mapper.setElementsShopFlags("world", 1, 64, 1, visible, hologram);
                assertThat(shopQuery.shopsInChunk("world", 0, 0)).hasSize(3).allSatisfy(row -> {
                    assertThat(row.visible()).isEqualTo(row.signX() == 2 || visible);
                    assertThat(row.hologram()).isEqualTo(row.signX() == 2 || hologram);
                });
            }
        }
    }

    @Test
    void archivedBusinessAccountShopIsExcludedFromSearchAndSuggestions() throws Exception {
        int archivedAccount = insertAccount("BUSINESS", "Closed LLC", true);
        int activeAccount = insertAccount("BUSINESS", "Open LLC", false);
        insertShop("world", 1, 64, 1, "DIAMOND", false, archivedAccount, "BUSINESS", null, null, 1, 1);
        insertShop("world", 2, 64, 2, "EMERALD", false, activeAccount, "BUSINESS", null, null, 1, 1);

        assertThat(shopQuery.searchShops(ShopSearchQuery.builder().itemKey("DIAMOND").build()))
                .isEmpty();
        assertThat(shopQuery.matchingItemKeys("DIA", 10)).isEmpty();
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder().itemKey("EMERALD").build()))
                .hasSize(1);
        assertThat(shopQuery.matchingItemKeys("EME", 10)).containsExactly("EMERALD");
        // Reconciliation/chunk reads still see the row (active=1).
        assertThat(shopQuery.shopsInChunk("world", 0, 0)).hasSize(2);
    }

    @Test
    void archivedFirmShopIsExcludedEvenWhenItsAccountIsStillActive() throws Exception {
        int account = insertAccount("BUSINESS", "Firm Account", false);
        int archivedFirm = insertFirm("Defunct Firm", true);
        insertShop("world", 5, 64, 5, "DIAMOND", false, account, "BUSINESS", archivedFirm, null, 1, 1);

        assertThat(shopQuery.searchShops(ShopSearchQuery.builder().itemKey("DIAMOND").build()))
                .isEmpty();
        assertThat(shopQuery.matchingItemKeys("DIA", 10)).isEmpty();
        assertThat(shopQuery.shopsInChunk("world", 0, 0)).hasSize(1);
    }

    @Test
    void adminShopWithNoOwnerAccountRemainsDiscoverable() throws Exception {
        insertShop("world", 9, 64, 9, "DIAMOND", true, null, null, null, null, 1, 1);

        List<ShopResult> results = shopQuery.searchShops(
                ShopSearchQuery.builder().itemKey("DIAMOND").build());

        assertThat(results).hasSize(1);
        ShopResult result = results.get(0);
        assertThat(result.adminShop()).isTrue();
        assertThat(result.shopAccountId()).isNull();
        assertThat(result.shopFirmId()).isNull();
        assertThat(result.ownerName()).isNull();
    }

    // ---- multi-offer and world isolation ---------------------------------------

    @Test
    void shopsInSeparateDimensionsWithIdenticalCoordinatesDoNotOverwriteEachOther() throws Exception {
        market.upsertShop(adminRecord("world", 10, 64, 10, "DIAMOND"));
        market.upsertShop(adminRecord("world_nether", 10, 64, 10, "DIAMOND"));

        assertThat(countRows("SELECT COUNT(*) FROM chestshop_shop")).isEqualTo(2);
        List<ShopResult> all = shopQuery.searchShops(
                ShopSearchQuery.builder().itemKey("DIAMOND").build());
        assertThat(all).extracting(ShopResult::world).containsExactlyInAnyOrder("world", "world_nether");
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder()
                        .itemKey("DIAMOND")
                        .world("world")
                        .build()))
                .extracting(ShopResult::world)
                .containsExactly("world");
        assertThat(shopQuery.shopsInChunk("world", 0, 0)).hasSize(1);
        assertThat(shopQuery.shopsInChunk("world_nether", 0, 0)).hasSize(1);
    }

    @Test
    void multipleOffersAtOneShopStaySeparateAndDeactivatingOneLeavesTheOtherIntact() throws Exception {
        market.upsertShop(adminRecord("world", 12, 64, 12, "DIAMOND"));
        market.upsertShop(adminRecord("world", 12, 64, 12, "EMERALD"));
        market.updateShopStock("world", 12, 64, 12, 11, 33);
        market.updateShopOfferStock("world", 12, 64, 12, "DIAMOND", 7, 21);

        assertThat(countRows("SELECT COUNT(*) FROM chestshop_shop")).isEqualTo(2);
        ShopResult diamond = single(shopQuery.searchShops(
                ShopSearchQuery.builder().itemKey("DIAMOND").build()));
        ShopResult emerald = single(shopQuery.searchShops(
                ShopSearchQuery.builder().itemKey("EMERALD").build()));
        assertThat(diamond.currentStock()).isEqualTo(7);
        assertThat(diamond.estimatedCapacity()).isEqualTo(21);
        assertThat(emerald.currentStock()).isEqualTo(11);
        assertThat(emerald.estimatedCapacity()).isEqualTo(33);

        market.deactivateShopOffer("world", 12, 64, 12, "DIAMOND");

        assertThat(shopQuery.searchShops(ShopSearchQuery.builder().itemKey("DIAMOND").build()))
                .isEmpty();
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder().itemKey("EMERALD").build()))
                .hasSize(1);
        assertThat(flag("active", "world", 12, 64, 12, "DIAMOND")).isZero();
        assertThat(flag("active", "world", 12, 64, 12, "EMERALD")).isOne();
    }

    // ---- eligibility toggles ---------------------------------------------------

    @Test
    void shopBecomingEligibleAgainIsRediscovered() {
        market.upsertShop(adminRecord("world", 14, 64, 14, "DIAMOND"));
        assertThat(searchDiamond()).hasSize(1);

        market.setShopVisibility("world", 14, 64, 14, false);
        assertThat(searchDiamond()).isEmpty();
        assertThat(shopQuery.matchingItemKeys("DIA", 10)).isEmpty();

        market.setShopVisibility("world", 14, 64, 14, true);
        assertThat(searchDiamond()).hasSize(1);
        assertThat(shopQuery.matchingItemKeys("DIA", 10)).containsExactly("DIAMOND");

        market.deactivateShop("world", 14, 64, 14);
        assertThat(searchDiamond()).isEmpty();

        market.upsertShop(adminRecord("world", 14, 64, 14, "DIAMOND"));
        assertThat(searchDiamond()).hasSize(1);
    }

    @Test
    void suggestionsAndSearchApplyTheSameVisibilityAndArchivalRules() throws Exception {
        insertShop("world", 1, 64, 1, "DIAMOND", false, null, null, null, null, 1, 1);
        insertShop("world", 2, 64, 2, "DIAMOND_BLOCK", false, null, null, null, null, 1, 0);
        insertShop("world", 3, 64, 3, "DIAMOND_ORE", false, null, null, null, null, 0, 1);
        int archivedAccount = insertAccount("GOVERNMENT", "Closed Dept", true);
        insertShop("world", 4, 64, 4, "DIAMOND_AXE", false, archivedAccount, "GOVERNMENT", null, null, 1, 1);
        int archivedFirm = insertFirm("Closed Firm", true);
        int activeAccount = insertAccount("BUSINESS", "Open Firm Account", false);
        insertShop("world", 5, 64, 5, "DIAMOND_HOE", false, activeAccount, "BUSINESS", archivedFirm, null, 1, 1);

        List<ShopResult> results = shopQuery.searchShops(ShopSearchQuery.builder()
                .itemKey("DIAMOND")
                .fuzzy(true)
                .build());
        assertThat(results).extracting(ShopResult::itemKey).containsExactly("DIAMOND");
        assertThat(shopQuery.matchingItemKeys("DIAMOND", 20)).containsExactly("DIAMOND");
    }

    // ---- chunk boundaries ------------------------------------------------------

    @Test
    void chunkBoundariesResolveNegativeAndPositiveCoordinatesCorrectly() throws Exception {
        int[] xs = {-17, -16, -1, 0, 15, 16};
        for (int x : xs) {
            insertShop("world", x, 64, 0, "X_" + x, false, null, null, null, null, 1, 1);
        }
        int[] zs = {-17, -16, -1, 0, 15, 16};
        for (int z : zs) {
            insertShop("world", 100, 64, z, "Z_" + z, false, null, null, null, null, 1, 1);
        }

        assertThat(shopQuery.shopsInChunk("world", -2, 0))
                .extracting(ShopResult::itemKey)
                .containsExactly("X_-17");
        assertThat(shopQuery.shopsInChunk("world", -1, 0))
                .extracting(ShopResult::itemKey)
                .containsExactlyInAnyOrder("X_-16", "X_-1");
        assertThat(shopQuery.shopsInChunk("world", 0, 0))
                .extracting(ShopResult::itemKey)
                .containsExactlyInAnyOrder("X_0", "X_15");
        assertThat(shopQuery.shopsInChunk("world", 1, 0))
                .extracting(ShopResult::itemKey)
                .containsExactly("X_16");

        assertThat(shopQuery.shopsInChunk("world", 6, -2))
                .extracting(ShopResult::itemKey)
                .containsExactly("Z_-17");
        assertThat(shopQuery.shopsInChunk("world", 6, -1))
                .extracting(ShopResult::itemKey)
                .containsExactlyInAnyOrder("Z_-16", "Z_-1");
        assertThat(shopQuery.shopsInChunk("world", 6, 0))
                .extracting(ShopResult::itemKey)
                .containsExactlyInAnyOrder("Z_0", "Z_15");
        assertThat(shopQuery.shopsInChunk("world", 6, 1))
                .extracting(ShopResult::itemKey)
                .containsExactly("Z_16");

        List<ShopLocation> locations = shopQuery.locationsInChunk("world", -1, 0);
        assertThat(locations)
                .extracting(ShopLocation::signX)
                .containsExactlyInAnyOrder(-16, -1);
    }

    // ---- item keys and fuzzy search -------------------------------------------

    @Test
    void customItemKeysRemainDistinctFromPlainMaterialKeys() throws Exception {
        insertShop("world", 20, 64, 20, "DIAMOND", false, null, null, null, null, 1, 1);
        insertShopCustom("world", 21, 64, 21, "DIAMOND", "DIAMOND#abc123", "Excalibur", 1, 1);

        assertThat(shopQuery.searchShops(ShopSearchQuery.builder().itemKey("DIAMOND").build()))
                .extracting(ShopResult::itemKey)
                .containsExactly("DIAMOND");
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder().itemKey("DIAMOND#abc123").build()))
                .extracting(ShopResult::itemKey)
                .containsExactly("DIAMOND#abc123");
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder()
                        .itemKey("DIAMOND")
                        .fuzzy(true)
                        .build()))
                .extracting(ShopResult::itemKey)
                .containsExactlyInAnyOrder("DIAMOND", "DIAMOND#abc123");
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder()
                        .itemKey("DIAMOND")
                        .equivalentItemKeys(java.util.Set.of("DIAMOND#abc123"))
                        .build()))
                .extracting(ShopResult::itemKey)
                .containsExactlyInAnyOrder("DIAMOND", "DIAMOND#abc123");
    }

    @Test
    void fuzzySearchHandlesCaseAndSpecialCharactersSafely() throws Exception {
        insertShop("world", 30, 64, 30, "DIAMOND", false, null, null, null, null, 1, 1);
        insertShop("world", 31, 64, 31, "DIAMOND_BLOCK", false, null, null, null, null, 1, 1);
        insertShop("world", 32, 64, 32, "Enchanted Book#9fD", false, null, null, null, null, 1, 1);
        insertShop("world", 33, 64, 33, "MOD:ITEM_WITH_UNDERSCORE", false, null, null, null, null, 1, 1);

        assertThat(shopQuery.searchShops(ShopSearchQuery.builder()
                        .itemKey("diamond")
                        .fuzzy(true)
                        .build()))
                .extracting(ShopResult::itemKey)
                .containsExactlyInAnyOrder("DIAMOND", "DIAMOND_BLOCK");
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder()
                        .itemKey("Book#9fD")
                        .fuzzy(true)
                        .build()))
                .extracting(ShopResult::itemKey)
                .containsExactly("Enchanted Book#9fD");
        // A quote in the search term is bound as a parameter, never SQL-injected.
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder()
                        .itemKey("O'Brien")
                        .fuzzy(true)
                        .build()))
                .isEmpty();
        // LIKE wildcards are part of the existing SQL contract: an underscore matches any
        // single character (this is identical to stock ShopQueryMapper's LIKE query).
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder()
                        .itemKey("MOD:ITEM_")
                        .fuzzy(true)
                        .build()))
                .extracting(ShopResult::itemKey)
                .containsExactly("MOD:ITEM_WITH_UNDERSCORE");
        assertThat(shopQuery.searchShops(ShopSearchQuery.builder()
                        .itemKey("Enchanted Book#9fD")
                        .fuzzy(true)
                        .equivalentItemKeys(java.util.Set.of("DIAMOND_BLOCK"))
                        .build()))
                .extracting(ShopResult::itemKey)
                .containsExactlyInAnyOrder("Enchanted Book#9fD", "DIAMOND_BLOCK");
    }

    // ---- helpers ---------------------------------------------------------------

    private List<ShopResult> searchDiamond() {
        return shopQuery.searchShops(ShopSearchQuery.builder().itemKey("DIAMOND").build());
    }

    private static ShopResult single(List<ShopResult> results) {
        assertThat(results).hasSize(1);
        return results.get(0);
    }

    private static ChestShopShopRecord adminRecord(String world, int x, int y, int z, String itemKey) {
        return new ChestShopShopRecord(
                world,
                x,
                y,
                z,
                true,
                null,
                null,
                null,
                null,
                itemKey,
                itemKey,
                itemKey,
                false,
                null,
                new BigDecimal("5.00"),
                null,
                1,
                10,
                20,
                UUID.nameUUIDFromBytes(("world:" + world).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private void insertShop(
            String world,
            int x,
            int y,
            int z,
            String itemKey,
            boolean admin,
            Integer accountId,
            String accountType,
            Integer firmId,
            UUID ownerUuid,
            int active,
            int visible)
            throws Exception {
        insertShopRow(world, x, y, z, itemKey, itemKey, itemKey, 0, admin, accountId, accountType, firmId, ownerUuid,
                active, visible);
    }

    private void insertShopCustom(
            String world,
            int x,
            int y,
            int z,
            String material,
            String itemKey,
            String itemName,
            int active,
            int visible)
            throws Exception {
        insertShopRow(world, x, y, z, material, itemKey, itemName, 1, false, null, null, null, null, active, visible);
    }

    private void insertShopRow(
            String world,
            int x,
            int y,
            int z,
            String material,
            String itemKey,
            String itemName,
            int custom,
            boolean admin,
            Integer accountId,
            String accountType,
            Integer firmId,
            UUID ownerUuid,
            int active,
            int visible)
            throws Exception {
        String sql = """
                INSERT INTO chestshop_shop
                  (world, sign_x, sign_y, sign_z, is_admin_shop, shop_account_id, shop_account_type,
                   shop_firm_id, shop_owner_uuid_bin, material, item_key, item_name, item_custom,
                   buy_price, batch_qty, current_stock, estimated_capacity, active, visible, hologram)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 5.00, 1, 10, 20, ?, ?, 1)
                """;
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, world);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            ps.setBoolean(5, admin);
            if (accountId == null) ps.setNull(6, java.sql.Types.INTEGER);
            else ps.setInt(6, accountId);
            if (accountType == null) ps.setNull(7, java.sql.Types.VARCHAR);
            else ps.setString(7, accountType);
            if (firmId == null) ps.setNull(8, java.sql.Types.INTEGER);
            else ps.setInt(8, firmId);
            if (ownerUuid == null) ps.setNull(9, java.sql.Types.BINARY);
            else ps.setBytes(9, uuidBytes(ownerUuid));
            ps.setString(10, material);
            ps.setString(11, itemKey);
            ps.setString(12, itemName);
            ps.setInt(13, custom);
            ps.setInt(14, active);
            ps.setInt(15, visible);
            ps.executeUpdate();
        }
    }

    private int insertAccount(String type, String displayName, boolean archived) throws Exception {
        String sql = "INSERT INTO accounts (account_type, owner_uuid_bin, display_name, is_archived) "
                + "VALUES (?, ?, ?, ?)";
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, type);
            ps.setBytes(2, uuidBytes(UUID.randomUUID()));
            ps.setString(3, displayName);
            ps.setBoolean(4, archived);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getInt(1);
            }
        }
    }

    private int insertFirm(String displayName, boolean archived) throws Exception {
        String sql = "INSERT INTO firm (display_name, proprietor_uuid_bin, is_archived) VALUES (?, ?, ?)";
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, displayName);
            ps.setBytes(2, uuidBytes(UUID.randomUUID()));
            ps.setBoolean(3, archived);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getInt(1);
            }
        }
    }

    private long countRows(String sql) throws Exception {
        try (Connection c = dataSource.getConnection();
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private int flag(String column, String world, int x, int y, int z, String itemKey) {
        String sql = "SELECT " + column + " FROM chestshop_shop WHERE world=? AND sign_x=? AND sign_y=? "
                + "AND sign_z=? AND item_key=?";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, world);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            ps.setString(5, itemKey);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getInt(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] uuidBytes(UUID uuid) {
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }
}
