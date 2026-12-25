package io.paradaux.business.services.impl;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.internal.model.FirmPlayer;
import io.paradaux.business.mappers.FirmPlayerMapper;
import io.paradaux.business.services.FirmPlayerService;
import io.paradaux.business.threading.MainThreadAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Singleton
public class FirmPlayerServiceImpl implements FirmPlayerService {

    private final FirmPlayerMapper mapper;
    private final MainThreadAccess mainThread;

    @Inject
    public FirmPlayerServiceImpl(FirmPlayerMapper mapper, MainThreadAccess mainThread) {
        this.mapper = mapper;
        this.mainThread = mainThread;
    }

    @Override
    public Optional<FirmPlayer> findByUuid(UUID uuid) {
        if (uuid == null) return Optional.empty();
        return Optional.ofNullable(mapper.getByUuid(uuid.toString()));
    }

    @Override
    public Optional<FirmPlayer> findByUuid(String uuid) {
        if (uuid == null) return Optional.empty();
        return Optional.ofNullable(mapper.getByUuid(uuid));
    }

    @Override
    public Optional<FirmPlayer> findByName(String name) {
        if (name == null || name.isBlank()) return Optional.empty();
        return Optional.ofNullable(mapper.getByName(name));
    }

    @Override
    public List<FirmPlayer> searchByPrefix(String prefix, int limit) {
        int resolvedLimit = (limit <= 0 || limit > 100) ? 20 : limit;
        String p = (prefix == null) ? "" : prefix.trim();
        return mapper.searchByPrefix(escapeLike(p), resolvedLimit);
    }

    /** Escapes the LIKE metacharacters so a typed prefix is matched literally. */
    static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    public List<FirmPlayer> listRecentPlayers(int limit) {
        return mapper.listRecent(Math.max(1, limit));
    }

    @Override
    public boolean isOnline(FirmPlayer player) {
        return isOnline(player.getUniqueId());
    }

    @Override
    public boolean isOnline(UUID uuid) {
        return uuid != null && mainThread.read(() -> online(uuid) != null);
    }

    @Override
    public ServerPlayer getPlayer(FirmPlayer player) {
        UUID uuid = player.getUniqueId();
        return uuid == null ? null : mainThread.read(() -> online(uuid));
    }

    private static ServerPlayer online(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : server.getPlayerList().getPlayer(uuid);
    }
}
