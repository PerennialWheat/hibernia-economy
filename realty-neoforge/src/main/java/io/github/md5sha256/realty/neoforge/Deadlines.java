package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.localisation.MessageKeys;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** The {@code <deadline>} placeholder of a payment message, in the configured date format. */
public final class Deadlines {

    private Deadlines() {
    }

    public static @NotNull String format(@NotNull SimpleDateFormat dateFormat, @NotNull LocalDateTime dateTime) {
        // The configured SimpleDateFormat instance is shared across command threads.
        synchronized (dateFormat) {
            return dateFormat.format(java.sql.Timestamp.valueOf(dateTime));
        }
    }

    public static @NotNull String format(@NotNull SimpleDateFormat dateFormat, @NotNull Instant instant) {
        synchronized (dateFormat) {
            return dateFormat.format(java.util.Date.from(instant));
        }
    }

    public static @NotNull TagResolver placeholder(@NotNull MessageContainer messages,
                                                   @NotNull SimpleDateFormat dateFormat,
                                                   @Nullable LocalDateTime deadline) {
        return deadline != null
                ? Placeholder.unparsed("deadline", format(dateFormat, deadline))
                : Placeholder.component("deadline", messages.messageFor(MessageKeys.PAY_DEADLINE_UNKNOWN));
    }

    public static @NotNull TagResolver placeholder(@NotNull MessageContainer messages,
                                                   @NotNull SimpleDateFormat dateFormat,
                                                   @Nullable Instant deadline) {
        return placeholder(messages, dateFormat,
                deadline != null ? LocalDateTime.ofInstant(deadline, ZoneId.systemDefault()) : null);
    }
}
