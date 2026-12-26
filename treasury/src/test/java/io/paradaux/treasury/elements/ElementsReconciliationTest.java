package io.paradaux.treasury.elements;

import io.paradaux.treasury.api.market.ShopLocation;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.mappers.ShopQueryMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class ElementsReconciliationTest {
    @Test
    void onlyAdvertiseVaultItemsThatElementsCanActuallySell() {
        var linked = new com.tac5studios.elementsvault.shop.OfferStock("key", 3, 5, 8, 1, 1);
        var disabled = new com.tac5studios.elementsvault.shop.OfferStock("key", 3, 5, 3, 1, 1);
        var unlimited = new com.tac5studios.elementsvault.shop.OfferStock(
                "key", Integer.MAX_VALUE, 0, Integer.MAX_VALUE, 1, 1);
        org.junit.jupiter.api.Assertions.assertEquals(8, ElementsShopSync.quantity(linked, true));
        org.junit.jupiter.api.Assertions.assertEquals(3, ElementsShopSync.quantity(linked, false));
        org.junit.jupiter.api.Assertions.assertEquals(3, ElementsShopSync.quantity(disabled, true));
        org.junit.jupiter.api.Assertions.assertNull(ElementsShopSync.quantity(unlimited, true));
    }

    @Test
    void onlyMissingPositionsInKnownNeoForgeWorldsAreRetired() {
        var query = mock(ShopQueryMapper.class);
        var market = mock(ChestShopMarketMapper.class);
        var sync = new ElementsShopSync(null, null, null, query, market, null, null, null, null);
        UUID world = UUID.randomUUID();
        var live = new ShopLocation("world", world, 1, 2, 3);
        var missing = new ShopLocation("world", world, 4, 5, 6);
        when(query.reconciliationCandidates(false)).thenReturn(List.of(live, missing,
                new ShopLocation("world", null, 4, 5, 6),
                new ShopLocation("world", UUID.randomUUID(), 4, 5, 6),
                new ShopLocation("unloaded", world, 4, 5, 6)));

        sync.retireMissing(Map.of("world", world), Set.of(live), false);

        verify(market).retireMissingOffers(missing, false);
        verifyNoMoreInteractions(market);
    }
}
