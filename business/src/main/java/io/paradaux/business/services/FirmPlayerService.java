package io.paradaux.business.services;

import io.paradaux.business.internal.model.FirmPlayer;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FirmPlayerService {

    Optional<FirmPlayer> findByUuid(UUID uuid);

    Optional<FirmPlayer> findByUuid(String uuid);

    Optional<FirmPlayer> findByName(String name);

    List<FirmPlayer> searchByPrefix(String prefix, int limit);

    /** The {@code limit} most recently seen players; backs the in-memory name index. Queries the database. */
    List<FirmPlayer> listRecentPlayers(int limit);

    boolean isOnline(FirmPlayer player);

    boolean isOnline(UUID uuid);

    ServerPlayer getPlayer(FirmPlayer player);
}
