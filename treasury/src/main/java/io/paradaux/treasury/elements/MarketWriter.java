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
    private final StockQueue pending = new StockQueue();
    private final java.util.Set<UUID> restoredPayments = new java.util.HashSet<>();
    private final ConcurrentLinkedQueue<Sale> sales = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<ChestShopSaleRecord> notifications = new ConcurrentLinkedQueue<>();
    static final int REQUEST_LIMIT = 128;
    private final Semaphore interactiveSlots = new Semaphore(REQUEST_LIMIT);
    private final Semaphore previewSlots = new Semaphore(REQUEST_LIMIT);
    private final java.util.concurrent.atomic.LongAdder rejected = new java.util.concurrent.atomic.LongAdder();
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
        // Paid trades without a stock update already have their complete row.
        if (sale.paid() && sale.record().shopStock() == null) {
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
        pending.put(write);
    }

    void forget(UUID token) {
        pending.remove(token);
    }

    private final ConcurrentLinkedQueue<Runnable> completions = new ConcurrentLinkedQueue<>();
    private final Set<Request<?>> outstanding = ConcurrentHashMap.newKeySet();
    private volatile boolean aborted;

    static final class OutcomeUnknown extends IllegalStateException {
        OutcomeUnknown() {
            super("Market operation interrupted during shutdown. Verify the outcome before retrying.");
        }
    }

    // The same FIFO worker orders position retirement, reload reconciliation and listing changes.
    <T> void submit(java.util.function.Supplier<T> work, java.util.function.BiConsumer<T, RuntimeException> done) {
        // Accepted registry writes and delivery acknowledgments must drain even after
        // new interactive work has been disabled.
        this.<T>bounded(worker, null, request -> {
            barrier();
            request.run(work);
        }).whenComplete((value, failure) -> {
            if (failure != null) LOG.warn("Market worker operation failed", failure);
            done.accept(value, failure == null ? null : (RuntimeException) failure);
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

        private boolean started;
        private boolean published;

        void run(Supplier<T> work) {
            try {
                synchronized (this) {
                    if (published || aborted) return;
                    if (slots != null) check();
                    started = true;
                }
                publish(work.get(), null);
            } catch (RuntimeException failure) {
                fail(failure);
            }
        }

        void fail(RuntimeException failure) {
            publish(null, failure);
        }

        // Publish once, even if JDBC returns after the server's shutdown deadline.
        synchronized void publish(T value, RuntimeException error) {
            if (published) return;
            published = true;
            completions.add(() -> {
                outstanding.remove(this);
                if (slots != null) slots.release();
                if (error == null) result.complete(value);
                else result.completeExceptionally(error);
            });
        }

        synchronized void stop() {
            if (!published) fail(started ? new OutcomeUnknown()
                    : new RejectedExecutionException("Market stopped before execution"));
        }
    }

    // Serialize admission with shutdown, never with SQL or game-thread callbacks.
    private synchronized <T> CompletionStage<T> bounded(ExecutorService executor, Semaphore slots,
                                                        java.util.function.Consumer<Request<T>> start) {
        if (closing() || (slots != null && !slots.tryAcquire())) {
            if (slots != null) rejected.increment();
            return CompletableFuture.failedFuture(new RejectedExecutionException("Market busy"));
        }
        var request = new Request<T>(slots);
        outstanding.add(request);
        try {
            executor.execute(() -> {
                try {
                    start.accept(request);
                } catch (RuntimeException failure) {
                    request.fail(failure);
                }
            });
        } catch (RejectedExecutionException stopped) {
            outstanding.remove(request);
            if (slots != null) slots.release();
            request.result.completeExceptionally(stopped);
        }
        return request.result;
    }

    void stopped() {
        // A driver may still finish after the deadline. Preserve the session for review.
        if (!aborted) recovery.stopped();
    }

    boolean closing() {
        return worker.isShutdown();
    }

    void dispatch() {
        for (Runnable next; (next = completions.poll()) != null;) next.run();
        ChestShopSaleRecord next;
        while ((next = notifications.poll()) != null) MarketApiImpl.dispatchSaleEvent(next);
    }

    private volatile long retrySales, retryStock;

    // Safe even while the database worker is blocked. Include results awaiting game-thread dispatch.
    String status() {
        return "Market payments " + (REQUEST_LIMIT - interactiveSlots.availablePermits()) + "/" + REQUEST_LIMIT
                + ", previews " + (REQUEST_LIMIT - previewSlots.availablePermits()) + "/" + REQUEST_LIMIT
                + ", admission refusals " + rejected.sum() + ", pending stock updates " + pending.size()
                + ", oldest pending stock " + pending.ageMillis() + " ms"
                + ", stock retry " + (retryStock != 0) + ", sale retry " + (retrySales != 0);
    }

    void flush() {
        if (ready(retryStock)) {
            try {
                // Crossing a stack boundary changes capacity for every offer. Drain a
                // bounded burst without competing with sales or extending slow queries.
                long start = System.nanoTime();
                flushStock();
                for (int i = 1; i < 4 && pending.size() >= BATCH && sales.isEmpty()
                        && System.nanoTime() - start < TimeUnit.MILLISECONDS.toNanos(8); i++) {
                    flushStock();
                }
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
                        if (!restoredPayments.contains(sale.id()) || row.taxAmount().signum() <= 0
                                || mapper.restoreLegacyTax(sale.id(), row.txnId(), row.taxAmount(), row.shopStock(),
                                io.paradaux.treasury.utils.Idempotency.sha256("chestshop:tax:" + sale.id())) != 1) {
                            throw new IllegalStateException("Missing or mismatched paid sale " + sale.id());
                        }
                        updated = true;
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

    // One consumer. Coalesce in place until a successful write. Producers never wait for SQL.
    static final class StockQueue {
        private static final class Entry {
            final long since;
            StockWrite value;

            Entry(long since) { this.since = since; }
        }

        private final java.util.LinkedHashMap<UUID, Entry> rows = new java.util.LinkedHashMap<>();
        private final java.util.function.LongSupplier clock;

        StockQueue() { this(System::nanoTime); }
        StockQueue(java.util.function.LongSupplier clock) { this.clock = clock; }

        synchronized long ageMillis() {
            return rows.isEmpty() ? 0 : TimeUnit.NANOSECONDS.toMillis(
                    clock.getAsLong() - rows.firstEntry().getValue().since);
        }

        synchronized void put(StockWrite write) {
            rows.computeIfAbsent(write.token(), ignored -> new Entry(clock.getAsLong())).value = write;
        }
        synchronized void remove(UUID token) { rows.remove(token); }
        synchronized int size() { return rows.size(); }
        synchronized boolean isEmpty() { return rows.isEmpty(); }

        synchronized List<StockWrite> batch() {
            if (rows.isEmpty()) return List.of();
            var batch = new ArrayList<StockWrite>(BATCH);
            for (Entry entry : rows.values()) {
                batch.add(entry.value);
                if (batch.size() == BATCH) break;
            }
            return batch;
        }

        synchronized void written(List<StockWrite> batch) {
            for (StockWrite write : batch) {
                Entry latest = rows.remove(write.token());
                // Requeue in-flight changes behind tokens still waiting for their first turn.
                if (latest != null && !latest.value.equals(write)) put(latest.value);
            }
        }
    }

    void flushStock() {
        List<StockWrite> batch = pending.batch();
        if (batch.isEmpty()) return;
        mapper.writeStock(batch);
        pending.written(batch);
    }

    @Override
    public void close() {
        close(10, TimeUnit.SECONDS);
    }

    void close(long timeout, TimeUnit unit) {
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        synchronized (this) {
            if (closing()) return;
            worker.execute(() -> {
                barrier();
                retrySales = retryStock = 0;
                while (!aborted) {
                    flush();
                    if ((retrySales != 0 || sales.isEmpty()) && (retryStock != 0 || pending.isEmpty())) break;
                }
            });
            previews.shutdown();
            worker.shutdown();
        }
        // Release waiting inventory handoffs. closing() prevents any new reservation.
        for (var task : completions) {
            if (task instanceof java.util.concurrent.FutureTask<?> && completions.remove(task)) task.run();
        }
        boolean drained = false;
        try {
            if (await(worker, deadline)) {
                transfers.shutdown();
                drained = await(transfers, deadline) && await(previews, deadline);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            if (!drained) {
                aborted = true;
                LOG.warn("Market shutdown interrupted or timed out. Check unresolved payments and delivery journals.");
            }
            // Only the server thread removes outstanding requests. Freeze pending outcomes
            // before interrupting JDBC so an ambiguous commit cannot look like a refusal.
            outstanding.forEach(Request::stop);
            if (!drained) {
                worker.shutdownNow();
                transfers.shutdownNow();
                previews.shutdownNow();
            }
            dispatch();
        }
    }

    private static boolean await(ExecutorService executor, long deadline) throws InterruptedException {
        return executor.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
    }
}
