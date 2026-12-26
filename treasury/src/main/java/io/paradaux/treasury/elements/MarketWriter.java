package io.paradaux.treasury.elements;

import com.google.gson.Gson;
import io.paradaux.treasury.api.market.ChestShopSaleRecord;
import io.paradaux.treasury.internal.api.MarketApiImpl;
import io.paradaux.treasury.mappers.ChestShopMarketMapper;
import io.paradaux.treasury.mappers.ChestShopMarketMapper.StockWrite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Only immutable data crosses to the writer. Game events stay on the server thread. */
final class MarketWriter implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(MarketWriter.class);
    private static final Gson JSON = new Gson();
    private static final int BATCH = 64;
    private final ChestShopMarketMapper mapper;
    private final Path directory;
    private final ConcurrentHashMap<UUID, StockWrite> pending = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> restoredPayments = new java.util.HashSet<>();
    private final ConcurrentLinkedQueue<Sale> sales = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<ChestShopSaleRecord> notifications = new ConcurrentLinkedQueue<>();
    static final int REQUEST_LIMIT = 128;
    private final Semaphore interactiveSlots = new Semaphore(REQUEST_LIMIT);
    private final Semaphore previewSlots = new Semaphore(REQUEST_LIMIT);
    private final ExecutorService previews = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("Treasury-preview").daemon().factory());
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("Treasury-market").daemon().factory());

    // Only the FIFO worker touches running. No pool thread waits for another
    // payment, and the pool never holds an unbounded backlog of resolved routes.
    private static final int TRANSFER_LIMIT = 2;
    private final ExecutorService transfers = Executors.newFixedThreadPool(TRANSFER_LIMIT,
            Thread.ofPlatform().name("Treasury-transfer-", 0).daemon().factory());
    private final Set<Running> running = new HashSet<>();

    record Payment<T>(int sender, int receiver, Supplier<T> commit) {
        static <T> Payment<T> exclusive(Supplier<T> work) {
            return new Payment<>(-1, -1, work);
        }
    }

    private record Running(UUID from, UUID to, int sender, int receiver, CompletableFuture<Void> done) {
        boolean touches(int id) {
            return sender == id || receiver == id;
        }
    }

    private void barrier() {
        for (var active : running) active.done.join();
        running.clear();
    }

    // Older journal entries deserialize with paid=false and retain insert-on-replay semantics.
    record Lookup(UUID owner, String serverShop) {}

    private java.util.function.BiFunction<Lookup, ChestShopSaleRecord, ChestShopSaleRecord> enrich;

    void ownerLookup(java.util.function.BiFunction<Lookup, ChestShopSaleRecord, ChestShopSaleRecord> lookup) {
        this.enrich = lookup;
    }

    record Sale(UUID id, long time, ChestShopSaleRecord record, boolean paid, Lookup lookup) {
        Sale(UUID id, long time, ChestShopSaleRecord record, boolean paid) {
            this(id, time, record, paid, null);
        }

        Sale(UUID id, long time, ChestShopSaleRecord record) {
            this(id, time, record, false);
        }
    }

    MarketWriter(ChestShopMarketMapper mapper, Path directory) {
        this.mapper = mapper;
        this.directory = directory;
        this.recovery = new TradeRecovery(directory.resolveSibling("pending-deliveries"), mapper);
    }

    private final TradeRecovery recovery;

    TradeRecovery recovery() {
        return recovery;
    }

    // Only the worker waits. A timed-out request cannot later mutate the world.
    boolean reserve(java.util.function.BooleanSupplier action) {
        if (closing()) return false;
        var request = new java.util.concurrent.FutureTask<Boolean>(() -> !closing() && action.getAsBoolean());
        completions.add(request);
        if (closing() && completions.remove(request)) return false;
        try {
            return request.get(2, TimeUnit.SECONDS);
        } catch (Exception failure) {
            request.cancel(false);
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("Inventory handoff failed", failure);
        }
    }

    void start() {
        worker.execute(recovery::restore);
        worker.execute(this::restore);
        worker.scheduleWithFixedDelay(this::flush, 100, 100, TimeUnit.MILLISECONDS);
    }

    private Path path(UUID id) {
        return directory.resolve(id + ".json");
    }

    void restore() {
        if (!Files.isDirectory(directory)) return;
        try (var files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                try {
                    Sale sale = JSON.fromJson(Files.readString(file), Sale.class);
                    if (sale.record() == null || !file.equals(path(sale.id()))) throw new IOException("Invalid sale");
                    if (sale.paid()) restoredPayments.add(sale.id());
                    sales.add(sale);
                } catch (IOException | RuntimeException failure) {
                    LOG.error("Cannot replay sale file {}, retaining it", file, failure);
                }
            }
        } catch (IOException failure) {
            LOG.error("Cannot scan pending shop sales", failure);
        }
    }

    // Paid trades already have the ledger, sale and a durable inventory intent. This task
    // precedes delivered() on the same FIFO. Free trades still need their first durable record.
    void record(Sale sale) {
        if (sale.paid() && !closing()) worker.execute(() -> { barrier(); enqueue(sale); });
        else enqueue(sale);
    }

    // A retry never replays the actual trade.
    void enqueue(Sale sale) {
        // Unlimited, untaxed paid trades already have their complete row. No file or SQL update.
        if (sale.paid() && sale.record().shopStock() == null && sale.record().taxAmount().signum() == 0) {
            notifications.add(sale.record());
            return;
        }
        try {
            Path temp = directory.resolve(sale.id() + ".tmp");
            String payload = JSON.toJson(sale);
            try {
                Files.writeString(temp, payload);
            } catch (java.nio.file.NoSuchFileException missingDirectory) {
                Files.createDirectories(directory);
                Files.writeString(temp, payload);
            }
            Files.move(temp, path(sale.id()), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException failure) {
            LOG.error("Could not journal sale {}, retaining in memory", sale.id(), failure);
        }
        sales.add(sale);
    }

    void queue(StockWrite write) {
        pending.put(write.token(), write);
    }

    void forget(UUID token) {
        pending.remove(token);
    }

    private final ConcurrentLinkedQueue<Runnable> completions = new ConcurrentLinkedQueue<>();

    // The same FIFO worker orders position retirement, reload reconciliation and listing changes.
    <T> void submit(java.util.function.Supplier<T> work, java.util.function.BiConsumer<T, RuntimeException> done) {
        worker.execute(() -> {
            try {
                barrier();
                T result = work.get();
                completions.add(() -> done.accept(result, null));
            } catch (RuntimeException failure) {
                LOG.warn("Market worker operation failed", failure);
                completions.add(() -> done.accept(null, failure));
            }
        });
    }

    // Display reads may lag writes. Never use this lane to authorize a payment.
    <T> CompletionStage<T> preview(Supplier<T> read) {
        return bounded(previews, previewSlots, request -> request.run(read));
    }

    <T> CompletionStage<T> submitAsync(Supplier<T> work) {
        return bounded(worker, interactiveSlots, request -> {
            barrier();
            request.run(work);
        });
    }

    <T> CompletionStage<T> transfer(UUID from, UUID to, Supplier<Payment<T>> resolve) {
        return bounded(worker, interactiveSlots, request -> {
            running.removeIf(active -> active.done.isDone());
            // Resolution itself can seed an empty wallet. Wait before looking
            // up a UUID that participated on either side of an earlier payment.
            for (var active : running) {
                if (active.from.equals(from) || active.to.equals(from)
                        || active.from.equals(to) || active.to.equals(to)) active.done.join();
            }
            request.check();
            Payment<T> payment = resolve.get();
            if (payment.sender < 0 || payment.receiver < 0) {
                barrier();
                request.run(payment.commit);
                return;
            }
            for (var active : running) {
                if (active.touches(payment.sender) || active.touches(payment.receiver)) active.done.join();
            }
            // Resolve while the lanes are busy, but never queue a backlog
            // between resolving an account and committing to it.
            if (running.size() == TRANSFER_LIMIT) {
                CompletableFuture.anyOf(running.stream().map(Running::done)
                        .toArray(CompletableFuture[]::new)).join();
            }
            running.removeIf(active -> active.done.isDone());
            var done = CompletableFuture.runAsync(() -> request.run(payment.commit), transfers);
            running.add(new Running(from, to, payment.sender, payment.receiver, done));
        });
    }

    private final class Request<T> {
        final CompletableFuture<T> result = new CompletableFuture<>();
        final long submitted = System.nanoTime();
        final Semaphore slots;

        Request(Semaphore slots) {
            this.slots = slots;
        }

        void check() {
            if (closing() || System.nanoTime() - submitted > TimeUnit.SECONDS.toNanos(5)) {
                throw new RejectedExecutionException("Market request expired before start");
            }
        }

        void run(Supplier<T> work) {
            try {
                check();
                T value = work.get();
                completions.add(() -> {
                    slots.release();
                    result.complete(value);
                });
            } catch (RuntimeException failure) {
                fail(failure);
            }
        }

        void fail(RuntimeException failure) {
            completions.add(() -> {
                slots.release();
                result.completeExceptionally(failure);
            });
        }
    }

    // Admission covers work, database I/O and undelivered completions.
    private <T> CompletionStage<T> bounded(ExecutorService executor, Semaphore slots,
                                            java.util.function.Consumer<Request<T>> start) {
        if (closing() || !slots.tryAcquire()) {
            return CompletableFuture.failedFuture(new RejectedExecutionException("Market busy"));
        }
        var request = new Request<T>(slots);
        try {
            executor.execute(() -> {
                try {
                    start.accept(request);
                } catch (RuntimeException failure) {
                    request.fail(failure);
                }
            });
        } catch (RejectedExecutionException stopped) {
            slots.release();
            request.result.completeExceptionally(stopped);
        }
        return request.result;
    }

    boolean closing() {
        return worker.isShutdown();
    }

    void dispatch() {
        for (Runnable next; (next = completions.poll()) != null;) next.run();
        ChestShopSaleRecord next;
        while ((next = notifications.poll()) != null) MarketApiImpl.dispatchSaleEvent(next);
    }

    private long retrySales, retryStock;

    void flush() {
        if (ready(retryStock)) {
            try {
                flushStock();
                retryStock = 0;
            } catch (RuntimeException failure) {
                retryStock = failed(failure);
            }
        }
        if (!ready(retrySales)) return;
        retrySales = 0;
        for (int i = 0; i < BATCH; i++) {
            Sale sale = sales.poll();
            if (sale == null) break;
            try {
                if (sale.paid()) {
                    var row = sale.record();
                    boolean updated = mapper.completeSale(sale.id(), row.txnId(), row.taxAmount(), row.shopStock()) == 1;
                    if (!updated && !mapper.receiptMatches(sale.id(), row.txnId(), row.taxAmount(), row.shopStock())) {
                        throw new IllegalStateException("Missing or mismatched paid sale " + sale.id());
                    }
                    if (updated || !restoredPayments.contains(sale.id())) notifications.add(row);
                    restoredPayments.add(sale.id()); // also guard a retry after failed file removal
                } else {
                    var row = sale.lookup() == null ? sale.record() : enrich.apply(sale.lookup(), sale.record());
                    var parameters = MarketApiImpl.saleParameters(row);
                    parameters.put("tradeId", sale.id());
                    parameters.put("occurredAt", new Timestamp(sale.time()));
                    try {
                        mapper.insertSale(parameters);
                        notifications.add(row);
                    } catch (RuntimeException failure) {
                        // Includes a crash after commit and before file removal.
                        if (!mapper.saleRecorded(sale.id())) throw failure;
                    }
                }
                Files.deleteIfExists(path(sale.id()));
                restoredPayments.remove(sale.id());
            } catch (IOException | RuntimeException failure) {
                sales.add(sale);
                retrySales = failed(failure);
                break;
            }
        }
    }

    private static boolean ready(long deadline) {
        return deadline == 0 || System.nanoTime() - deadline >= 0;
    }

    private long failed(Exception failure) {
        LOG.warn("Market persistence failed. Retrying in five seconds", failure);
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    }

    void flushStock() {
        if (pending.isEmpty()) return;
        List<StockWrite> batch = new ArrayList<>(BATCH);
        for (StockWrite write : pending.values()) {
            batch.add(write);
            if (batch.size() == BATCH) break;
        }
        if (batch.isEmpty()) return;
        mapper.writeStock(batch);
        // Preserve a newer snapshot that arrived during the SQL call.
        for (StockWrite write : batch) pending.remove(write.token(), write);
    }

    @Override
    public void close() {
        worker.execute(() -> {
            barrier();
            retrySales = retryStock = 0;
            do {
                flush();
            } while ((retrySales == 0 && !sales.isEmpty()) || (retryStock == 0 && !pending.isEmpty()));
        });
        previews.shutdown();
        worker.shutdown();
        // Release any waiting reservation while closing() prevents it from touching inventory.
        for (var task : completions) {
            if (task instanceof java.util.concurrent.FutureTask<?> && completions.remove(task)) task.run();
        }
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            if (!worker.awaitTermination(10, TimeUnit.SECONDS)) {
                worker.shutdownNow();
                LOG.warn("Market writer timed out. Pending sale files will replay on startup");
            }
            if (!previews.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                previews.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            previews.shutdownNow();
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
        transfers.shutdown();
        dispatch();
    }
}
