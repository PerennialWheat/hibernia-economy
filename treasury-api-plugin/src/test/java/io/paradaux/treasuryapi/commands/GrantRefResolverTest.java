package io.paradaux.treasuryapi.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.paradaux.treasuryapi.commands.resolvers.GrantRefResolver;
import io.paradaux.treasuryapi.services.PendingGrantCache;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.Test;

class GrantRefResolverTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    @Test
    void completesOnlyThePlayersOwnPendingGrants() {
        PendingGrantCache cache = new PendingGrantCache();
        ServerPlayer player = mock(ServerPlayer.class);
        UUID uuid = UUID.randomUUID();
        CommandSourceStack source = mock(CommandSourceStack.class);
        when(source.getPlayer()).thenReturn(player);
        when(player.getUUID()).thenReturn(uuid);
        cache.put(uuid, List.of("abc", "abd"));
        cache.put(UUID.randomUUID(), List.of("abz"));
        GrantRefResolver resolver = new GrantRefResolver(cache);

        assertThat(resolver.suggestions("ab", source)).containsExactly("abc", "abd");
        assertThat(resolver.suggestions("abd", source)).containsExactly("abd");
        assertThat(resolver.suggestions("", mock(CommandSourceStack.class))).isEmpty();
    }
}
