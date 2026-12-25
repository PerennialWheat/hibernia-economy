package io.github.md5sha256.realty.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Durable inbox for Realty notices whose recipients were offline. Replaces Paper's
 * Essentials mail / player-notifications adapters with a small file under
 * {@code config/realty/pending-notifications.json}: messages are stored as MiniMessage strings,
 * pruned by age and per-player count, and drained on the next login.
 */
public final class OfflineNotificationStore {

    private static final int VERSION = 1;
    private static final int MAX_PER_PLAYER = 100;
    private static final long MAX_AGE_MILLIS = 30L * 24L * 60L * 60L * 1000L;
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private record Entry(@NotNull String message, long queuedAt) {
    }

    private final Path file;
    private final Logger logger;
    private final Executor executor;
    private final LongSupplier clock;
    private final Map<UUID, Deque<Entry>> pending = new LinkedHashMap<>();
    private CompletableFuture<Void> saveChain = CompletableFuture.completedFuture(null);
    private boolean dirty;

    public OfflineNotificationStore(@NotNull Path file, @NotNull Logger logger, @NotNull Executor executor) {
        this(file, logger, executor, System::currentTimeMillis);
    }

    OfflineNotificationStore(@NotNull Path file, @NotNull Logger logger, @NotNull Executor executor,
                             @NotNull LongSupplier clock) {
        this.file = file;
        this.logger = logger;
        this.executor = executor;
        this.clock = clock;
        reload();
    }

    /** Re-reads the file from disk, replacing the in-memory queue. */
    public synchronized void reload() {
        pending.clear();
        dirty = false;
        if (Files.notExists(file)) {
            return;
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return;
            }
            JsonElement root = JsonParser.parseString(raw);
            if (!root.isJsonObject()) {
                quarantine("root is not a JSON object");
                return;
            }
            JsonObject body = root.getAsJsonObject();
            JsonElement pendingNode = body.get("pending");
            if (pendingNode == null || !pendingNode.isJsonObject()) {
                return;
            }
            long cutoff = clock.getAsLong() - MAX_AGE_MILLIS;
            for (Map.Entry<String, JsonElement> playerEntry : pendingNode.getAsJsonObject().entrySet()) {
                UUID player;
                try {
                    player = UUID.fromString(playerEntry.getKey());
                } catch (IllegalArgumentException invalid) {
                    continue;
                }
                if (!playerEntry.getValue().isJsonArray()) {
                    continue;
                }
                Deque<Entry> queue = new ArrayDeque<>();
                for (JsonElement element : playerEntry.getValue().getAsJsonArray()) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    JsonObject object = element.getAsJsonObject();
                    String message = object.has("message") && object.get("message").isJsonPrimitive()
                            ? object.get("message").getAsString() : null;
                    long queuedAt = object.has("queuedAt") && object.get("queuedAt").isJsonPrimitive()
                            ? object.get("queuedAt").getAsLong() : 0L;
                    if (message == null || message.isBlank() || queuedAt < cutoff) {
                        continue;
                    }
                    queue.addLast(new Entry(message, queuedAt));
                }
                while (queue.size() > MAX_PER_PLAYER) {
                    queue.removeFirst();
                }
                if (!queue.isEmpty()) {
                    pending.put(player, queue);
                }
            }
        } catch (IOException | RuntimeException failure) {
            quarantine("could not be read: " + failure.getMessage());
        }
    }

    private void quarantine(String reason) {
        logger.warning("Realty offline notifications file " + file + " " + reason
                + "; starting with an empty inbox (the old file is kept as .corrupt)");
        try {
            Path backup = file.resolveSibling(file.getFileName() + ".corrupt");
            Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // best effort
        }
        pending.clear();
    }

    /** Queues a notice for a player who is not online right now. */
    public synchronized void enqueue(@NotNull UUID target, @NotNull Component message) {
        long now = clock.getAsLong();
        String serialized;
        try {
            serialized = MINI.serialize(message);
        } catch (RuntimeException failure) {
            logger.log(Level.FINE, "Could not serialize an offline Realty notice for " + target, failure);
            return;
        }
        Deque<Entry> queue = pending.computeIfAbsent(target, ignored -> new ArrayDeque<>());
        long cutoff = now - MAX_AGE_MILLIS;
        while (!queue.isEmpty() && queue.peekFirst().queuedAt() < cutoff) {
            queue.removeFirst();
        }
        queue.addLast(new Entry(serialized, now));
        while (queue.size() > MAX_PER_PLAYER) {
            queue.removeFirst();
        }
        dirty = true;
        scheduleSave();
    }

    /** Removes and returns every queued notice for the player, oldest first. */
    public @NotNull List<Component> drain(@NotNull UUID target) {
        List<String> messages;
        synchronized (this) {
            Deque<Entry> queue = pending.remove(target);
            if (queue == null || queue.isEmpty()) {
                return List.of();
            }
            long cutoff = clock.getAsLong() - MAX_AGE_MILLIS;
            messages = new ArrayList<>(queue.size());
            for (Entry entry : queue) {
                if (entry.queuedAt() >= cutoff) {
                    messages.add(entry.message());
                }
            }
            dirty = true;
            scheduleSave();
        }
        List<Component> components = new ArrayList<>(messages.size());
        for (String message : messages) {
            try {
                components.add(MINI.deserialize(message));
            } catch (RuntimeException failure) {
                logger.log(Level.FINE, "Dropping an unreadable offline Realty notice for " + target, failure);
            }
        }
        return components;
    }

    /** Number of notices waiting for the player. */
    public synchronized int count(@NotNull UUID target) {
        Deque<Entry> queue = pending.get(target);
        return queue == null ? 0 : queue.size();
    }

    /** Writes the current queue to disk immediately, if it has unsaved changes. */
    public synchronized void flush() {
        if (dirty) {
            saveNow();
        }
    }

    private synchronized void scheduleSave() {
        saveChain = saveChain.handle((ignored, failure) -> null).thenRunAsync(() -> {
            synchronized (this) {
                if (dirty) {
                    saveNow();
                }
            }
        }, executor);
    }

    private void saveNow() {
        JsonObject pendingNode = new JsonObject();
        long cutoff = clock.getAsLong() - MAX_AGE_MILLIS;
        for (Map.Entry<UUID, Deque<Entry>> playerEntry : pending.entrySet()) {
            JsonArray array = new JsonArray();
            for (Entry entry : playerEntry.getValue()) {
                if (entry.queuedAt() < cutoff) {
                    continue;
                }
                JsonObject object = new JsonObject();
                object.addProperty("message", entry.message());
                object.addProperty("queuedAt", entry.queuedAt());
                array.add(object);
            }
            if (!array.isEmpty()) {
                pendingNode.add(playerEntry.getKey().toString(), array);
            }
        }
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.add("pending", pendingNode);
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, root.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            dirty = false;
        } catch (IOException | RuntimeException failure) {
            logger.log(Level.WARNING, "Could not save Realty offline notifications to " + file, failure);
        }
    }

    /** The file this store writes, exposed for diagnostics and reload messages. */
    public @NotNull Path file() {
        return file;
    }
}
