package io.paradaux.business.commands.resolvers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.services.FirmService;
import io.paradaux.business.services.FirmSuggestionCache;
import io.paradaux.business.services.impl.FirmSuggestionCacheImpl;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Pure resolve/suggestions behaviour of {@link FirmNameResolver}
 * (business/testing/0004). resolve() just wraps a non-blank token (existence is
 * validated downstream); suggestions() is fed by {@link FirmSuggestionCache}.
 * Console (a null CommandSender, i.e. not a Player) falls back to all active firms.
 */
@ExtendWith(MockitoExtension.class)
class FirmNameResolverTest {

    @Mock
    FirmService firms;

    private FirmNameResolver resolver() {
        return new FirmNameResolver(new FirmSuggestionCacheImpl(firms, Runnable::run));
    }

    private static Firm firm(String displayName) {
        Firm f = new Firm();
        f.setDisplayName(displayName);
        return f;
    }

    // ---- resolve --------------------------------------------------------------

    @Test
    void resolve_wrapsAndTrimsNonBlankToken() {
        assertThat(resolver().resolve("  Acme  ", null)).contains(new FirmName("Acme"));
    }

    @Test
    void resolve_rejectsBlankAndNull() {
        assertThat(resolver().resolve("   ", null)).isEmpty();
        assertThat(resolver().resolve(null, null)).isEmpty();
    }

    @Test
    void playerSuggestionsStayWithOwnFirmsButOtherNamesResolve() {
        FirmSuggestionCache cache = org.mockito.Mockito.mock(FirmSuggestionCache.class);
        java.util.UUID player = java.util.UUID.randomUUID();
        when(cache.playerFirmNames(player)).thenReturn(List.of("Acme"));
        FirmNameResolver resolver = new FirmNameResolver(cache);

        assertThat(resolver.suggestionsFor("", player)).containsExactly("Acme");
        assertThat(resolver.suggestionsFor("Glob", player)).isEmpty();
        assertThat(resolver.resolve("Globex", null)).contains(new FirmName("Globex"));
        org.mockito.Mockito.verify(cache, org.mockito.Mockito.never()).activeFirmNames();
    }

    // ---- suggestions: console (non-Player sender) → all active firms ----------

    @Test
    void suggestions_forConsole_useActiveFirmNames() {
        when(firms.listAllActiveFirms()).thenReturn(List.of(firm("Acme"), firm("Globex")));

        FirmNameResolver resolver = resolver();
        assertThat(resolver.suggestions("", org.mockito.Mockito.mock(net.minecraft.commands.CommandSourceStack.class))).isEmpty();
        assertThat(resolver.suggestions("", org.mockito.Mockito.mock(net.minecraft.commands.CommandSourceStack.class))).containsExactlyInAnyOrder("Acme", "Globex");
    }

    @Test
    void suggestions_forConsole_prefixFilters() {
        when(firms.listAllActiveFirms()).thenReturn(List.of(firm("Acme"), firm("Globex")));

        FirmNameResolver resolver = resolver();
        resolver.suggestions("ac", org.mockito.Mockito.mock(net.minecraft.commands.CommandSourceStack.class)); // cold: kicks the load
        assertThat(resolver.suggestions("ac", org.mockito.Mockito.mock(net.minecraft.commands.CommandSourceStack.class))).containsExactly("Acme");
    }
}
