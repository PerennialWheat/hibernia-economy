package io.paradaux.business.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import io.paradaux.business.internal.model.FirmPlayer;
import io.paradaux.business.mappers.FirmPlayerMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FirmPlayerServiceImplTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    @Mock
    FirmPlayerMapper mapper;

    private FirmPlayerServiceImpl svc;
    @Mock
    MockedStatic<ServerLifecycleHooks> hooks;

    @BeforeEach
    void setUp() {
        var scheduler = Mockito.mock(HiberniaScheduler.class);
        Mockito.lenient().when(scheduler.isMainThread()).thenReturn(true);
        svc = new FirmPlayerServiceImpl(mapper, new io.paradaux.business.threading.MainThreadAccess(scheduler));
    }

    private void online(UUID id, ServerPlayer player) {
        var server = Mockito.mock(MinecraftServer.class);
        var list = Mockito.mock(PlayerList.class);
        hooks.when(ServerLifecycleHooks::getCurrentServer).thenReturn(server);
        when(server.getPlayerList()).thenReturn(list);
        when(list.getPlayer(id)).thenReturn(player);
    }

    @Test
    void findByUuid_nullReturnsEmpty() {
        assertThat(svc.findByUuid((UUID) null)).isEmpty();
    }

    @Test
    void findByUuid_returnsPlayer() {
        UUID id = UUID.randomUUID();
        FirmPlayer p = new FirmPlayer();
        when(mapper.getByUuid(id.toString())).thenReturn(p);
        assertThat(svc.findByUuid(id)).contains(p);
    }

    @Test
    void findByUuidString_nullReturnsEmpty() {
        assertThat(svc.findByUuid((String) null)).isEmpty();
    }

    @Test
    void findByUuidString_returnsPlayer() {
        FirmPlayer p = new FirmPlayer();
        when(mapper.getByUuid("abc")).thenReturn(p);
        assertThat(svc.findByUuid("abc")).contains(p);
    }

    @Test
    void findByName_blankReturnsEmpty() {
        assertThat(svc.findByName(null)).isEmpty();
        assertThat(svc.findByName("  ")).isEmpty();
    }

    @Test
    void findByName_returnsPlayer() {
        FirmPlayer p = new FirmPlayer();
        when(mapper.getByName("Alice")).thenReturn(p);
        assertThat(svc.findByName("Alice")).contains(p);
    }

    @ParameterizedTest
    @CsvSource({
        // requested limit -> limit passed to the mapper (1..100 kept, else default 20)
        "-1, 20",
        "0, 20",
        "1, 1",
        "50, 50",
        "100, 100",
        "101, 20",
        "200, 20",
    })
    void searchByPrefix_passesTheClampedLimitAndTrimmedPrefixToTheMapper(int requested, int expected) {
        List<FirmPlayer> rows = List.of(new FirmPlayer());
        when(mapper.searchByPrefix("ali", expected)).thenReturn(rows);

        assertThat(svc.searchByPrefix("  ali  ", requested)).isSameAs(rows);

        ArgumentCaptor<String> prefix = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(mapper).searchByPrefix(prefix.capture(), limit.capture());
        assertThat(prefix.getValue()).isEqualTo("ali");
        assertThat(limit.getValue()).isEqualTo(expected);
    }

    @Test
    void searchByPrefix_escapesLikeMetacharacters() {
        svc.searchByPrefix("A_e%x\\", 5);
        verify(mapper).searchByPrefix("A\\_e\\%x\\\\", 5);
    }

    @Test
    void searchByPrefix_nullPrefixBecomesEmpty() {
        List<FirmPlayer> rows = List.of(new FirmPlayer());
        when(mapper.searchByPrefix("", 20)).thenReturn(rows);

        assertThat(svc.searchByPrefix(null, 0)).isSameAs(rows);
        verify(mapper).searchByPrefix("", 20);
    }

    @Test
    void isOnlineByUuid_truthyWhenServerReturnsPlayer() {
        UUID id = UUID.randomUUID();
        ServerPlayer p = Mockito.mock(ServerPlayer.class);
        online(id, p);
        assertThat(svc.isOnline(id)).isTrue();
    }

    @Test
    void isOnlineByUuid_falseWhenServerReturnsNull() {
        UUID id = UUID.randomUUID();
        online(id, null);
        assertThat(svc.isOnline(id)).isFalse();
    }

    @Test
    void isOnlineByPlayer_resolvesUniqueId() {
        UUID id = UUID.randomUUID();
        FirmPlayer fp = new FirmPlayer();
        fp.setPlayerUuid(id.toString());
        online(id, Mockito.mock(ServerPlayer.class));
        assertThat(svc.isOnline(fp)).isTrue();
    }

    @Test
    void getPlayer_delegatesToServer() {
        UUID id = UUID.randomUUID();
        FirmPlayer fp = new FirmPlayer();
        fp.setPlayerUuid(id.toString());
        ServerPlayer p = Mockito.mock(ServerPlayer.class);
        online(id, p);
        assertThat(svc.getPlayer(fp)).isSameAs(p);
    }
}
