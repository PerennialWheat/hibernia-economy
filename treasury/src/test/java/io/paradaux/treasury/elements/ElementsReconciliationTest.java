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
    void onlyMissingPositionsInKnownNeoForgeWorldsAreRetired() {
        var query = mock(ShopQueryMapper.class);
        var market = mock(ChestShopMarketMapper.class);
        var sync = new ElementsShopSync(null, null, null, query, market, null, null);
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
