package io.paradaux.treasury.elements;

import com.google.gson.Gson;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.utils.Idempotency;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Confined to the market worker. A ledger row alone cannot prove an inventory save. */
@lombok.extern.slf4j.Slf4j
final class TradeRecovery {
    record Intent(UUID id, UUID customer, String shop, String offer, boolean purchase, int quantity,
                  String amount, String item, String owner, String locations, boolean readOnlyReservation) {}

    private final Path directory;
    private final ChestShopMarketMapper mapper;
    private final Map<UUID, Intent> unresolved = new HashMap<>();
    private final Gson json = new Gson();
    // Only intents loaded at startup may be reviewed. Live deliveries can still be in flight.
    private final java.util.Set<UUID> interrupted = new java.util.HashSet<>();
    private boolean unreadable;
    private boolean crashReview;
    private volatile boolean recording;

    TradeRecovery(Path directory, ChestShopMarketMapper mapper) {
        this.directory = directory;
        this.mapper = mapper;
    }

    private Path path(UUID id) {
        return directory.resolve(id + ".json");
    }

    void restore() {
        try {
            Files.createDirectories(directory);
            preserveInterruptedSession();
            try (var paths = Files.newDirectoryStream(directory, "*.json")) {
                for (Path file : paths) {
                    Intent trade = json.fromJson(Files.readString(file), Intent.class);
                    if (trade == null || trade.id() == null || trade.customer() == null || trade.shop() == null
                            || !file.equals(path(trade.id()))) throw new IOException("Invalid intent " + file);
                    unresolved.put(trade.id(), trade);
                    interrupted.add(trade.id());
                    String status = status(trade.id());
                    // Virtual/admin purchases validate only. All stock changes happen AFTER
                    // payment. Old journals lack the flag and must remain under review.
                    if (trade.readOnlyReservation() && trade.purchase() && status.equals("unpaid")) {
                        archive(trade.id(), "auto-unpaid");
                        log.info("Released unpaid read-only reservation {}", trade.id());
                    } else {
                        log.error("Review interrupted trade {} for {} in shop {}. Settlement = {}. No automatic delivery.",
                                trade.id(), trade.customer(), trade.shop(), status);
                    }
                }
            }
        } catch (Exception failure) {
            unreadable = true;
            log.error("Cannot verify pending deliveries. Paid shop trades suspended.", failure);
        }
    }

    // A successful delivery callback does not imply that Minecraft persisted the inventory.
    // Keep affected daily evidence out of rotation after an abrupt exit. Do not replay it.
    private void preserveInterruptedSession() throws IOException {
        Path marker = directory.resolve("session.open");
        Path reviews = directory.resolve("crash-review");
        if (Files.exists(marker)) {
            Path session = reviews.resolve(UUID.randomUUID().toString());
            Files.createDirectories(session);
            try (var files = Files.newDirectoryStream(directory, "applied-????-??-??.jsonl")) {
                for (Path file : files) {
                    Files.move(file, session.resolve(file.getFileName()), StandardCopyOption.ATOMIC_MOVE);
                }
            }
            Files.delete(marker);
        }
        if (Files.isDirectory(reviews)) {
            try (var sessions = Files.list(reviews)) {
                crashReview = sessions.findAny().isPresent();
            }
            if (crashReview) log.warn("Check inventory saves against interrupted session evidence in {}", reviews);
        }
    }

    // Called after world shutdown, never from the earlier ServerStoppingEvent.
    void stopped() {
        if (!recording) return;
        try {
            Files.deleteIfExists(directory.resolve("session.open"));
        } catch (IOException failure) {
            log.warn("Could not close delivery evidence. Review it on next startup.", failure);
        }
    }

    private String status(UUID id) {
        return switch (mapper.settlementEvidence(id, Idempotency.sha256("chestshop:settle:" + id),
                Idempotency.sha256("chestshop:tax:" + id))) {
            case 0 -> "unpaid";
            case 2 -> "paid";
            default -> "inconsistent";
        };
    }

    String list(int page) {
        if (unreadable) return "Journal unavailable. Check server logs before restarting.";
        int pages = Math.max(1, (interrupted.size() + 4) / 5);
        if (page < 1 || page > pages) return "Choose a page from 1 to " + pages;
        var ids = interrupted.stream().sorted().skip((page - 1L) * 5).limit(5)
                .map(UUID::toString).toList();
        return (crashReview ? "Check pending-deliveries/crash-review for unsaved inventories.\n" : "")
                + interrupted.size() + " interrupted deliveries (" + page + "/" + pages + ")\n"
                + String.join("\n", ids) + (unresolved.size() > interrupted.size()
                ? "\nCurrent session has pending deliveries. Restart before manual review." : "");
    }

    String review(UUID id, String expected, UUID operator) {
        if (unreadable || !interrupted.contains(id)) return "No reviewable delivery with that ID.";
        var trade = unresolved.get(id);
        String state = status(id);
        if (expected == null) {
            return id + " " + state + " shop " + trade.shop() + " customer " + trade.customer()
                    + (trade.purchase() ? " bought " : " sold ") + trade.quantity() + " x " + trade.offer()
                    + " total " + trade.amount() + " owner " + trade.owner()
                    + "\nCheck the journal and saved inventories before confirming reconciliation.";
        }
        if (!state.equals(expected) || state.equals("inconsistent")) {
            return "Settlement mismatch. Review ledger and sale records. No changes made.";
        }
        archive(id, state + "-" + operator);
        log.warn("Operator {} confirmed reconciliation of {} delivery {}", operator, state, id);
        return "Archived " + id + ". No money or items moved.";
    }

    private void archive(UUID id, String reason) {
        Path reviewed = directory.resolve("reviewed");
        try {
            var current = json.fromJson(Files.readString(path(id)), Intent.class);
            if (!unresolved.get(id).equals(current)) throw new IOException("Journal changed during review " + id);
            Files.createDirectories(reviewed);
            Path target = reviewed.resolve(id + "-" + reason + ".json");
            if (Files.exists(target)) throw new IOException("Already archived " + id);
            Files.move(path(id), target, StandardCopyOption.ATOMIC_MOVE);
            interrupted.remove(id);
            unresolved.remove(id);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    void check(UUID customer, String shop) {
        if (unreadable || unresolved.values().stream().anyMatch(t -> t.customer().equals(customer) || t.shop().equals(shop))) {
            throw new IllegalStateException("Pending delivery needs review for " + shop + " or " + customer);
        }
    }

    void prepare(Intent trade) {
        check(trade.customer(), trade.shop());
        Path temp = directory.resolve(trade.id() + ".tmp");
        try {
            try (var file = FileChannel.open(temp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                var bytes = ByteBuffer.wrap(json.toJson(trade).getBytes(StandardCharsets.UTF_8));
                while (bytes.hasRemaining()) file.write(bytes);
                file.force(true);
            }
            Files.move(temp, path(trade.id()), StandardCopyOption.ATOMIC_MOVE);
            unresolved.put(trade.id(), trade);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    void delivered(UUID id) {
        var intent = unresolved.get(id);
        if (intent == null) throw new IllegalStateException("Unknown delivery " + id);
        // A Minecraft inventory change is not proof of a completed world save. Keep a
        // bounded, append-only review trail across that gap. Never replay these entries.
        try {
            if (!recording) {
                Files.writeString(directory.resolve("session.open"), java.time.Instant.now().toString(),
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.DSYNC);
                recording = true;
            }
            var today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
            if (!today.equals(logDay)) {
                try (var files = Files.newDirectoryStream(directory, "applied-????-??-??.jsonl")) {
                    for (Path file : files) {
                        String name = file.getFileName().toString();
                        if (name.matches("applied-[0-9]{4}-[0-9]{2}-[0-9]{2}[.]jsonl")
                                && name.compareTo("applied-" + today.minusDays(1) + ".jsonl") < 0) {
                            Files.deleteIfExists(file);
                        }
                    }
                }
                logDay = today;
            }
            var evidence = directory.resolve("applied-" + today + ".jsonl");
            var entry = json.toJsonTree(intent).getAsJsonObject();
            entry.addProperty("appliedAt", java.time.Instant.now().toString());
            Files.writeString(evidence, json.toJson(entry) + "\n", StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND, StandardOpenOption.DSYNC);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        acknowledge(id);
    }

    private java.time.LocalDate logDay;

    void acknowledge(UUID id) {
        try {
            Files.deleteIfExists(path(id));
            unresolved.remove(id);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
