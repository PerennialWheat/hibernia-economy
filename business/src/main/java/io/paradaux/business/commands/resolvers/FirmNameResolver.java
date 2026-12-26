package io.paradaux.business.commands.resolvers;

import io.paradaux.business.utils.Suggestions;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.commander.spi.ParameterResolver;
import io.paradaux.business.services.FirmSuggestionCache;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;

/**
 * Resolves a {@link FirmName} argument: accepts any non-blank token (existence is
 * validated downstream by the command), and tab-completes from the sender's own
 * firms (owned or employed). Console falls back to all active firms. PAR-13.
 */
@Singleton
public final class FirmNameResolver implements ParameterResolver<FirmName> {

    private final FirmSuggestionCache cache;

    @Inject
    public FirmNameResolver(FirmSuggestionCache cache) {
        this.cache = cache;
    }

    @Override
    public Class<FirmName> type() {
        return FirmName.class;
    }

    @Override
    public Optional<FirmName> resolve(String token, CommandSourceStack sender) {
        return (token == null || token.isBlank()) ? Optional.empty() : Optional.of(new FirmName(token.trim()));
    }

    @Override
    public List<String> suggestions(String prefix, CommandSourceStack sender) {
        ServerPlayer p = sender.getPlayer();
        return suggestionsFor(prefix, p == null ? null : p.getUUID());
    }

    List<String> suggestionsFor(String prefix, java.util.UUID player) {
        if (player != null) {
            return Suggestions.match(cache.playerFirmNames(player), prefix, 20);
        }
        return Suggestions.match(cache.activeFirmNames(), prefix, 20);
    }
}
