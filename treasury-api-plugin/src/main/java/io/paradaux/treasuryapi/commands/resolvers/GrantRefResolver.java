package io.paradaux.treasuryapi.commands.resolvers;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.spi.ParameterResolver;
import io.paradaux.treasuryapi.services.PendingGrantCache;
import java.util.List;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

public class GrantRefResolver implements ParameterResolver<GrantRef> {

    private final PendingGrantCache cache;

    @Inject
    public GrantRefResolver(PendingGrantCache cache) {
        this.cache = cache;
    }

    @Override
    public Class<GrantRef> type() {
        return GrantRef.class;
    }

    @Override
    public Optional<GrantRef> resolve(String input, CommandSourceStack sender) {
        return Optional.of(new GrantRef(input));
    }

    @Override
    public List<String> suggestions(String prefix, CommandSourceStack sender) {
        ServerPlayer player = sender.getPlayer();
        if (player == null) return List.of();
        return cache.get(player.getUUID()).stream()
                .filter(id -> id.startsWith(prefix))
                .toList();
    }
}
