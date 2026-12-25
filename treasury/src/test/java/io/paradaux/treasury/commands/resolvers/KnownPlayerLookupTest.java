package io.paradaux.treasury.commands.resolvers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.paradaux.treasury.services.PlayerDirectoryService;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** ADT-252: one lookup, usercache first and then the economy's player directory. */
class KnownPlayerLookupTest {

    private PlayerDirectoryService directory;
    private KnownPlayerLookup lookup;

    @BeforeEach
    void setUp() {
        directory = mock(PlayerDirectoryService.class);
        lookup = new KnownPlayerLookup(directory);
    }


    @Test
    void find_nameMissingFromTheUsercache_isResolvedThroughTheDirectory() {
        UUID uuid = UUID.randomUUID();
        when(directory.resolveUuidByName(".Bedrock1")).thenReturn(Optional.of(uuid));
        when(directory.resolveNameByUuid(uuid)).thenReturn(Optional.of(".Bedrock1"));

        KnownPlayer found = lookup.find(new PlayerName(".Bedrock1"));

        assertThat(found.getUniqueId()).isEqualTo(uuid);
        assertThat(found.getName()).isEqualTo(".Bedrock1");
    }

    @Test
    void find_directoryWithoutDisplayName_usesTypedName() {
        UUID uuid = UUID.randomUUID();
        when(directory.resolveUuidByName("Bob")).thenReturn(Optional.of(uuid));
        when(directory.resolveNameByUuid(uuid)).thenReturn(Optional.empty());

        KnownPlayer found = lookup.find("Bob");

        assertThat(found.getUniqueId()).isEqualTo(uuid);
        assertThat(found.getName()).isEqualTo("Bob");
    }

    @Test
    void find_unknownOrBlankName_isNull() {
        when(directory.resolveUuidByName("ghost")).thenReturn(Optional.empty());

        assertThat(lookup.find("ghost")).isNull();
        assertThat(lookup.find("  ")).isNull();
        assertThat(lookup.find((PlayerName) null)).isNull();
    }
}
