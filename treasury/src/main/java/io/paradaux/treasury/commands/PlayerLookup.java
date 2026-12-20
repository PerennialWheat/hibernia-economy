package io.paradaux.treasury.commands;

import com.mojang.authlib.GameProfile;
import io.paradaux.treasury.services.PlayerDirectoryService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.Optional;
import java.util.UUID;

/** NeoForge replacements for Bukkit's OfflinePlayer/usercache lookups. */
final class PlayerLookup {

    record Known(UUID uuid, String name, ServerPlayer online) {}

    private PlayerLookup() {}

    static Optional<Known> resolve(String name, PlayerDirectoryService directory) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            ServerPlayer online = server.getPlayerList().getPlayerByName(name);
            if (online != null) {
                return Optional.of(new Known(online.getUUID(), online.getGameProfile().getName(), online));
            }
        }
        // Offline names come from the login directory (economy_players), matching the
        // old Paper flow's cached-usercache -> DB-directory order without triggering a
        // blocking Mojang profile lookup from a command thread.
        Optional<UUID> resolved = directory.resolveUuidByName(name);
        if (resolved.isPresent()) {
            UUID uuid = resolved.get();
            String resolvedName = directory.resolveNameByUuid(uuid).orElse(name);
            ServerPlayer online = server == null ? null : server.getPlayerList().getPlayer(uuid);
            return Optional.of(new Known(uuid, resolvedName, online));
        }
        return Optional.empty();
    }

    static String nameOf(UUID uuid, PlayerDirectoryService directory, String fallback) {
        if (uuid == null) {
            return fallback;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            ServerPlayer online = server.getPlayerList().getPlayer(uuid);
            if (online != null) {
                return online.getGameProfile().getName();
            }
            Optional<GameProfile> cached = server.getProfileCache().get(uuid);
            if (cached.isPresent() && cached.get().getName() != null) {
                return cached.get().getName();
            }
        }
        return directory.resolveNameByUuid(uuid).orElse(fallback);
    }

    static String nameOf(UUID uuid, String fallback) {
        if (uuid == null) {
            return fallback;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            ServerPlayer online = server.getPlayerList().getPlayer(uuid);
            if (online != null) {
                return online.getGameProfile().getName();
            }
            Optional<GameProfile> cached = server.getProfileCache().get(uuid);
            if (cached.isPresent() && cached.get().getName() != null) {
                return cached.get().getName();
            }
        }
        return fallback;
    }

    static ServerPlayer online(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : server.getPlayerList().getPlayer(uuid);
    }
}
