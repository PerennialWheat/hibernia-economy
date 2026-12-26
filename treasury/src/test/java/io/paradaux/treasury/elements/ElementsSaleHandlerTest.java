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
    void negativeTotalsAreNotFreeTrades() {
        Money price = credits.of(BigInteger.ONE);
        Money negative = credits.of(BigInteger.ONE.negate());
        assertFalse(ElementsSaleHandler.validPrices(price, negative));
        assertFalse(ElementsSaleHandler.validPrices(negative, price));
        assertTrue(ElementsSaleHandler.validPrices(price, price));
    }
}
