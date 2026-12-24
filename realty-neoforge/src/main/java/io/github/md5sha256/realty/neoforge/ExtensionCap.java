package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.localisation.MessageKeys;
import io.github.md5sha256.realty.util.Digits;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * How many extensions a player may give a lease. A player holding {@code
 * realty.leasehold.extensions.unlimited} may give any number; otherwise the highest {@code
 * realty.leasehold.extensions.<n>} node they hold (read from LuckPerms) is their limit, and a
 * player with none may give 0. Console is unlimited.
 */
public sealed interface ExtensionCap {

    String NODE_PREFIX = "realty.leasehold.extensions.";
    String UNLIMITED_NODE = NODE_PREFIX + "unlimited";

    record Unlimited() implements ExtensionCap {
        @Override
        public @NotNull Optional<Component> refusal(@NotNull MessageContainer messages, int requested) {
            return Optional.empty();
        }
    }

    record AtMost(int max) implements ExtensionCap {
        @Override
        public @NotNull Optional<Component> refusal(@NotNull MessageContainer messages, int requested) {
            if (requested >= 0 && requested <= this.max) {
                return Optional.empty();
            }
            String key = requested < 0
                    ? MessageKeys.LEASEHOLD_EXTENSIONS_UNLIMITED_NOT_ALLOWED
                    : MessageKeys.LEASEHOLD_EXTENSIONS_ABOVE_CAP;
            return Optional.of(messages.messageFor(key, Placeholder.unparsed("cap", String.valueOf(this.max))));
        }
    }

    static @NotNull ExtensionCap of(@NotNull CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null || Permissions.has(source, UNLIMITED_NODE)) {
            return new Unlimited();
        }
        int max = 0;
        try {
            max = Math.max(max, LuckPermsBridge.maxNumericNode(player.getUUID(), NODE_PREFIX));
        } catch (RuntimeException | LinkageError ignored) {
            // no LuckPerms: fall through with 0
        }
        return new AtMost(max);
    }

    @NotNull Optional<Component> refusal(@NotNull MessageContainer messages, int requested);

    default @NotNull Optional<Component> refusalOfChange(@NotNull MessageContainer messages, int requested,
                                                         @Nullable Integer current) {
        boolean raises = current != null && (requested < 0 || requested > current);
        return raises ? refusal(messages, requested) : Optional.empty();
    }
}
