package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.shop.ShopRegistry;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static io.paradaux.treasury.elements.ContainerPresence.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ContainerPresenceTest {
    @Test
    void doubleChestRequiresBothPartsToResumeButOneAirBlockIsConclusive() {
        for (var other : values()) {
            assertThat(probe(other, MISSING)).isEqualTo(MISSING);
            assertThat(probe(MISSING, other)).isEqualTo(MISSING);
        }
        assertThat(probe(PRESENT, UNKNOWN)).isEqualTo(UNKNOWN);
        assertThat(probe(UNKNOWN, PRESENT)).isEqualTo(UNKNOWN);
        assertThat(probe(PRESENT, PRESENT)).isEqualTo(PRESENT);
    }

    @Test
    void noEvidenceDoesNotProveRemoval() {
        assertThat(probe()).isEqualTo(UNKNOWN);
        assertThat(probe(UNKNOWN)).isEqualTo(UNKNOWN);
        assertThat(probe(PRESENT)).isEqualTo(PRESENT);
    }

    @Test
    void restartingWithUnloadedChunksPreservesActiveAndRetiredListings() {
        assertThat(UNKNOWN.mayPublish(false)).isFalse();
        assertThat(UNKNOWN.mayPublish(true)).isTrue();
        assertThat(PRESENT.mayPublish(false)).isTrue();
        assertThat(MISSING.mayPublish(true)).isFalse();
    }

    @Test
    void plainServerLinksDoNotRequireAContainer() {
        var shop = new com.tac5studios.elementsvault.shop.ShopInfo("linked",
                com.tac5studios.elementsvault.shop.ShopSource.SERVER, null, null, "linked",
                com.tac5studios.elementsvault.shop.ShopType.BUY, true, List.of(), null, List.of(), null);
        var registry = mock(ShopRegistry.class);
        assertThat(inspect(shop, registry)).isEqualTo(PRESENT);
        verifyNoInteractions(registry);
    }

    @Test
    void confirmedReplacementSuspendsEvenWhenAContainerIsPresent() {
        var shop = new com.tac5studios.elementsvault.shop.ShopInfo("bound",
                com.tac5studios.elementsvault.shop.ShopSource.SERVER, null, null, "bound",
                com.tac5studios.elementsvault.shop.ShopType.BUY, true, List.of(), null, List.of(), java.time.Instant.EPOCH);
        var registry = mock(ShopRegistry.class);
        when(registry.containerReplaced(shop)).thenReturn(true);
        assertThat(inspect(shop, registry)).isEqualTo(MISSING);
        verify(registry, never()).stock(shop);
    }

    private static ContainerPresence probe(ContainerPresence... parts) {
        return inspectParts(List.of(parts), Function.identity());
    }
}
