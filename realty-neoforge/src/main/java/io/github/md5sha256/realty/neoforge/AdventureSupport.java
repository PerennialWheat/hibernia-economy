package io.github.md5sha256.realty.neoforge;

import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Converts Adventure components (messages.yml, sign lines, profiles) to vanilla Minecraft
 * components and sends them. Adventure is relocated inside the Realty jar, so conversion is the
 * only bridge text needs.
 */
public final class AdventureSupport {

    private AdventureSupport() {
    }

    public static @NotNull net.minecraft.network.chat.Component toVanilla(@NotNull net.kyori.adventure.text.Component component) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            try {
                String json = GsonComponentSerializer.gson().serialize(component);
                return net.minecraft.network.chat.Component.Serializer.fromJson(json, server.registryAccess());
            } catch (RuntimeException ignored) {
                // Fall through to plain text.
            }
        }
        return net.minecraft.network.chat.Component.literal(
                PlainTextComponentSerializer.plainText().serialize(component));
    }

    public static void send(@NotNull CommandSourceStack source, @NotNull net.kyori.adventure.text.Component message) {
        source.sendSuccess(() -> toVanilla(message), false);
    }

    public static void send(@NotNull ServerPlayer player, @NotNull net.kyori.adventure.text.Component message) {
        player.sendSystemMessage(toVanilla(message));
    }

    public static void actionBar(@NotNull ServerPlayer player, @NotNull net.kyori.adventure.text.Component message) {
        player.displayClientMessage(toVanilla(message), true);
    }

    /** Sends a raw Adventure component to a source; convenience for ported code that still uses Adventure types. */
    public static void sendRaw(@Nullable CommandSourceStack source, @NotNull net.kyori.adventure.text.Component message) {
        if (source != null) {
            send(source, message);
        }
    }
}
