package io.paradaux.treasury.elements;

import io.paradaux.treasury.mappers.ElementsServerShopAccountMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShopRoutingChangesTest {
    @Test
    void removalInvalidatesPendingAssignmentEvenWhenIdIsReused() {
        var state = new ShopRoutingChanges();
        Object assignment = state.begin("market");
        assertFalse(state.blocked("market"));
        assertNull(state.begin("market"));
        Object removal = state.removing("market");
        assertFalse(state.current("market", assignment));
        assertFalse(state.finish("market", assignment, true));
        assertTrue(state.blocked("MARKET"));
        assertTrue(state.finish("market", removal, false));
        assertTrue(state.blocked("market"));
        Object retry = state.begin("market");
        state.writing("market");
        assertTrue(state.finish("market", retry, true));
        assertFalse(state.blocked("market"));
    }

    @Test
    void failedQueryCannotMeanUseSystemAccount() {
        var mapper = mock(ElementsServerShopAccountMapper.class);
        var accounts = new ServerShopAccounts(mapper, null, null, null);
        when(mapper.findAccountId("market")).thenThrow(new IllegalStateException("offline"));
        assertThrows(IllegalStateException.class, () -> accounts.rawAccountId("Market"));
    }

    @Test
    void clearCannotDeleteADifferentAssignment() {
        var mapper = mock(ElementsServerShopAccountMapper.class);
        var accounts = new ServerShopAccounts(mapper, null, null, null);
        when(mapper.deleteMatching("market", 17)).thenReturn(0);
        assertFalse(accounts.clearIfUnchanged("market", 17));
        verify(mapper, never()).delete(anyString());
    }
}
