package io.paradaux.treasury.find;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.paradaux.treasury.api.ShopQueryApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.api.market.ShopResult;
import io.paradaux.treasury.elements.ElementsBridge;
import io.paradaux.treasury.elements.ElementsSaleHandler;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class FindSearchServiceTest {
    private final TreasuryApi api = mock(TreasuryApi.class);
    private final ShopQueryApi query = mock(ShopQueryApi.class);
    private final ElementsSaleHandler sales = mock(ElementsSaleHandler.class);
    private final FindState state = new FindState(null, "bread", "Bread", "world", null, 0, 0, 0, false);

    private FindSearchService service(List<ShopResult> rows) {
        var bridge = mock(ElementsBridge.class);
        when(sales.canTrade(any())).thenAnswer(call -> {
            Account account = call.getArgument(0);
            return account != null && !account.isArchived();
        });
        when(bridge.saleHandler()).thenReturn(sales);
        when(query.searchShops(any())).thenReturn(rows);
        return new FindSearchService(query, api, bridge);
    }

    private ShopResult row(Integer owner, boolean admin, int room) {
        return new ShopResult("world", null, 0, 0, 0, admin, owner, null, null, null, "owner",
                "bread", "bread", "Bread", false, null, null, BigDecimal.TEN, 2, 0, room, true, false);
    }

    @Test
    void repeatedOwnersReadOncePerSearchAndNeverReuseStaleBalances() {
        var service = service(Collections.nCopies(400, row(7, false, 2)));
        var owner = Account.builder().accountId(7).accountType(AccountType.BUSINESS).build();
        when(api.getAccountsByIds(List.of(7))).thenReturn(Map.of(7, owner));
        when(api.getBalancesByIds(List.of(7))).thenReturn(Map.of(7, BigDecimal.TEN)).thenReturn(Map.of());
        assertEquals(400, service.query(state).size());
        assertTrue(service.query(state).isEmpty());
        verify(api, times(2)).getAccountsByIds(List.of(7));
        verify(api, times(2)).getBalancesByIds(List.of(7));
        verifyNoMoreInteractions(api);
    }

    @Test
    void creditLimitsArchivedAccountsMissingOwnersAndCapacityAreRespected() {
        var owner = Account.builder().accountType(AccountType.GOVERNMENT).allowOverdraft(true)
                .creditLimit(BigDecimal.TEN).build();
        var service = service(List.of(row(1, false, 2), row(2, false, 2), row(3, false, 2),
                row(4, false, 2), row(5, false, 1), row(null, false, 2), row(null, true, 2)));
        when(sales.previewServerAccountId()).thenReturn(null);
        when(api.getAccountsByIds(List.of(1, 2, 3, 4))).thenReturn(Map.of(
                1, owner, 2, owner.withArchived(true), 3, owner.withCreditLimit(BigDecimal.ONE.negate())));
        var result = service.query(state);
        assertEquals(3, result.size());
        assertEquals(2, result.stream().filter(FoundShop::unlimitedFunds).count());
    }

    @Test
    void invalidServerFallbackCannotBecomeUnlimited() {
        var service = service(Collections.nCopies(20, row(null, true, 2)));
        when(sales.previewServerAccountId()).thenReturn(-1);
        assertTrue(service.query(state).isEmpty());
        verify(sales).previewServerAccountId();
    }

    @Test
    void boundsDistinctOwnersPerQuery() {
        var service = service(IntStream.range(0, 513).mapToObj(i -> row(i, false, 2)).toList());
        assertTrue(service.query(state).isEmpty());
        verify(api, times(2)).getAccountsByIds(any());
        verify(api, times(2)).getBalancesByIds(any());
    }
}
