package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.Currency;
import com.tac5studios.elementsvault.Money;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ElementsSaleHandlerTest {
    private final ElementsCurrency credits = new ElementsCurrency(null, "$0.00");

    @Test
    void foreignOrMixedPricesNeverUseTheLedger() {
        Currency other = mock(Currency.class);
        when(other.id()).thenReturn(ResourceLocation.parse("test:tokens"));
        Money token = new Money(other, BigInteger.ONE);
        Money zero = credits.zero();
        assertFalse(ElementsSaleHandler.handlesPrices(token, token));
        assertFalse(ElementsSaleHandler.handlesPrices(token, zero));
        assertFalse(ElementsSaleHandler.handlesPrices(zero, token));
        assertTrue(ElementsSaleHandler.validPrices(zero, zero));
    }

    @Test
    void badServerAccountDoesNotBecomeAnUnlimitedShop() {
        var config = mock(io.paradaux.treasury.internal.model.config.ElementsConfiguration.class);
        var assignments = mock(ServerShopAccounts.class);
        when(assignments.rawAccountId("market")).thenReturn(null);
        var handler = new ElementsSaleHandler(null, null, null, config, credits, null, assignments, null, null, null, null);
        assertNull(handler.serverSpendingLimit("market"));
        when(config.getServerEconomyAccount()).thenReturn("account:invalid");
        assertEquals(BigInteger.ZERO, handler.serverSpendingLimit("market").amount());
        assertEquals(-1, handler.serverAccountId());
    }

    @Test
    void browsingCannotSeedAConfiguredWalletOrAdvertiseABlockedGovernmentPayer() {
        var api = mock(io.paradaux.treasury.api.TreasuryApi.class);
        var config = mock(io.paradaux.treasury.internal.model.config.ElementsConfiguration.class);
        var backend = mock(ElementsCurrencyBackend.class);
        var handler = new ElementsSaleHandler(api, null, null, config, credits, backend, null, null, null, null, null);
        var id = java.util.UUID.randomUUID();
        assertNull(handler.previewServerAccountId());
        when(config.getServerEconomyAccount()).thenReturn(id.toString());
        when(backend.resolveAccountId(id, false)).thenReturn(-1);
        assertEquals(-1, handler.previewServerAccountId());
        verify(backend, never()).resolveAccountId(id, true);
        when(config.isGovernmentShopBlocked("blocked")).thenReturn(true);
        assertFalse(handler.canTrade(io.paradaux.treasury.model.economy.Account.builder()
                .accountType(io.paradaux.treasury.model.economy.AccountType.GOVERNMENT)
                .displayName("blocked").build()));
    }

    @Test
    void negativeTotalsAreNotFreeTrades() {
        Money price = credits.of(BigInteger.ONE);
        Money negative = credits.of(BigInteger.ONE.negate());
        assertFalse(ElementsSaleHandler.validPrices(price, negative));
        assertFalse(ElementsSaleHandler.validPrices(negative, price));
        assertTrue(ElementsSaleHandler.validPrices(price, price));
    }
}
