package io.paradaux.treasury.elements;

import com.google.gson.Gson;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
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
                  String amount, String item, String owner, String locations) {}

    private final Path directory;
    private final ChestShopMarketMapper mapper;
    private final Map<UUID, Intent> unresolved = new HashMap<>();
    private final Gson json = new Gson();
    private boolean unreadable;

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
            try (var paths = Files.newDirectoryStream(directory, "*.json")) {
                for (Path file : paths) {
                    Intent trade = json.fromJson(Files.readString(file), Intent.class);
                    if (trade == null || trade.id() == null || trade.customer() == null || trade.shop() == null
                            || !file.equals(path(trade.id()))) throw new IOException("Invalid intent " + file);
                    unresolved.put(trade.id(), trade);
                    log.error("Review interrupted trade {} for {} in shop {}. Recorded payment = {}. No automatic delivery.",
                            trade.id(), trade.customer(), trade.shop(), mapper.saleRecorded(trade.id()));
                }
            }
        } catch (Exception failure) {
            unreadable = true;
            log.error("Cannot verify pending deliveries. Paid shop trades suspended.", failure);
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
            Files.writeString(evidence, json.toJson(intent) + "\n", StandardOpenOption.CREATE,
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
