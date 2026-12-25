package io.github.md5sha256.realty.neoforge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import com.sk89q.worldguard.protection.regions.RegionType;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.AccountNameService;
import io.github.md5sha256.realty.api.PlayerNameService;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.Account;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * NeoForge port of Realty's {@code query-service} module: a private, secret-authenticated HTTP
 * endpoint inside the server that answers live WorldGuard geometry, player names and account names
 * for the standalone {@code realty-rest} service (and through it the web explorer). It is disabled
 * while {@code shared-secret} is empty, exactly like the Paper module.
 */
public final class QueryService {

    public static final int MAX_BATCH = 256;
    private static final String SECRET_HEADER = "X-Realty-Secret";

    private final Realty realty;
    private final Path configFile;
    private final Gson gson = new GsonBuilder().serializeNulls().create();
    private final NeoForgePlayerNameService playerNames = new NeoForgePlayerNameService();
    private final NeoForgeAccountNameService accountNames;
    private volatile Config config = Config.disabled();
    private volatile @Nullable Running running;

    public QueryService(@NotNull Realty realty, @NotNull Path configDir) {
        this.realty = realty;
        this.configFile = configDir.resolve("query-service.yml");
        this.accountNames = new NeoForgeAccountNameService(realty);
        seed();
        reload();
    }

    private void seed() {
        try {
            if (Files.notExists(configFile)) {
                try (InputStream in = QueryService.class.getResourceAsStream("/query-service.yml")) {
                    if (in != null) {
                        Files.copy(in, configFile, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        } catch (IOException failure) {
            realty.logger().log(Level.WARNING, "Could not seed config/realty/query-service.yml", failure);
        }
    }

    /** Re-reads config and restarts the HTTP endpoint; a broken edit keeps the previous server running. */
    public synchronized void reload() {
        Config next;
        try {
            next = loadConfig();
        } catch (RuntimeException | IOException failure) {
            realty.logger().log(Level.SEVERE, "query-service: failed to read config/realty/query-service.yml, keeping the running configuration", failure);
            return;
        }
        Config previousConfig = this.config;
        stopInternal();
        this.config = next;
        if (!next.httpEnabled()) {
            realty.logger().info("query-service disabled (shared-secret is empty; realty-rest will serve null geometry and names).");
            return;
        }
        try {
            start(next);
        } catch (RuntimeException failure) {
            realty.logger().log(Level.SEVERE, "query-service: failed to start on the new config, restarting on the previous one", failure);
            if (previousConfig.httpEnabled()) {
                try {
                    start(previousConfig);
                    this.config = previousConfig;
                } catch (RuntimeException second) {
                    realty.logger().log(Level.SEVERE, "query-service: could not restart on the previous config either", second);
                }
            }
        }
    }

    public synchronized void start() {
        if (running != null || !config.httpEnabled()) {
            return;
        }
        try {
            start(config);
        } catch (RuntimeException failure) {
            realty.logger().log(Level.SEVERE, "query-service: failed to start", failure);
        }
    }

    public synchronized void stop() {
        stopInternal();
    }

    private void stopInternal() {
        Running current = this.running;
        this.running = null;
        if (current != null) {
            try {
                current.close();
            } catch (RuntimeException failure) {
                realty.logger().log(Level.WARNING, "query-service: failed to stop cleanly", failure);
            }
        }
    }

    public boolean listening() {
        return running != null;
    }

    private void start(@NotNull Config cfg) {
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress(cfg.bindHost(), cfg.port()), 0);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not bind query-service to " + cfg.bindHost() + ":" + cfg.port(), failure);
        }
        ExecutorService executor = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "Realty-QueryService");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
        this.running = new Running(server, executor, cfg);
        realty.logger().info("query-service listening on http://" + cfg.bindHost() + ":" + cfg.port());
    }

    // =============================================================================================
    // Configuration
    // =============================================================================================

    public record ResourcePackEntry(String url, List<Map<String, Object>> attribution) {
    }

    public record Config(String sharedSecret, String bindHost, int port, Duration requestTimeout,
                         List<ResourcePackEntry> resourcePacks) {
        static Config disabled() {
            return new Config("", "127.0.0.1", 8123, Duration.ofMillis(1000), List.of());
        }

        boolean httpEnabled() {
            return sharedSecret != null && !sharedSecret.isBlank();
        }
    }

    private Config loadConfig() throws IOException {
        ConfigurationNode root = YamlConfigurationLoader.builder().path(configFile).build().load();
        String secret = root.node("shared-secret").getString("");
        String host = root.node("bind-host").getString("127.0.0.1");
        int port = root.node("port").getInt(8123);
        long timeoutMs = Math.max(1, root.node("request-timeout-ms").getLong(1000L));
        List<ResourcePackEntry> packs = new ArrayList<>();
        for (ConfigurationNode entry : root.node("resource-packs").childrenList()) {
            if (entry.isMap()) {
                String url = entry.node("url").getString();
                if (url == null || url.isBlank()) {
                    throw new IllegalStateException("resource-packs entries must have a url");
                }
                List<Map<String, Object>> credits = new ArrayList<>();
                for (ConfigurationNode credit : entry.node("attribution").childrenList()) {
                    if (credit.isMap()) {
                        String text = credit.node("text").getString();
                        if (text == null || text.isBlank()) {
                            throw new IllegalStateException("resource-packs attribution entries must have text");
                        }
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("text", text.trim());
                        String link = credit.node("url").getString();
                        item.put("url", link == null || link.isBlank() ? null : link.trim());
                        credits.add(item);
                    } else {
                        String text = credit.getString();
                        if (text == null || text.isBlank()) {
                            throw new IllegalStateException("resource-packs attribution entries must have text");
                        }
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("text", text.trim());
                        item.put("url", null);
                        credits.add(item);
                    }
                }
                packs.add(new ResourcePackEntry(url.trim(), List.copyOf(credits)));
            } else {
                String url = entry.getString();
                if (url == null || url.isBlank()) {
                    continue;
                }
                packs.add(new ResourcePackEntry(url.trim(), List.of()));
            }
        }
        for (int i = 0; i < packs.size(); i++) {
            for (int j = i + 1; j < packs.size(); j++) {
                if (packs.get(i).url().equals(packs.get(j).url())) {
                    throw new IllegalStateException("resource-packs lists the same pack twice: " + packs.get(i).url());
                }
            }
        }
        return new Config(secret, host, port, Duration.ofMillis(timeoutMs), List.copyOf(packs));
    }

    // =============================================================================================
    // HTTP routing
    // =============================================================================================

    private void handle(HttpExchange exchange) {
        try {
            Config cfg = this.config;
            if (!cfg.httpEnabled()) {
                respond(exchange, 503, error("SERVICE_DISABLED", "query-service is not enabled"));
                return;
            }
            String presented = exchange.getRequestHeaders().getFirst(SECRET_HEADER);
            if (presented == null || !MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8),
                    cfg.sharedSecret().getBytes(StandardCharsets.UTF_8))) {
                respond(exchange, 401, error("UNAUTHORIZED", "Missing or wrong X-Realty-Secret header"));
                return;
            }
            route(exchange, cfg);
        } catch (ApiFailure failure) {
            respond(exchange, failure.status, error(failure.code, failure.getMessage()));
        } catch (Throwable failure) {
            realty.logger().log(Level.SEVERE, "query-service: unhandled failure serving " + exchange.getRequestURI().getPath(), failure);
            respond(exchange, 500, error("INTERNAL_ERROR", "An unexpected error occurred"));
        } finally {
            exchange.close();
        }
    }

    private void route(HttpExchange exchange, Config cfg) {
        String method = exchange.getRequestMethod();
        List<String> segments = segments(exchange.getRequestURI());
        if (segments.size() == 1 && segments.get(0).equals("health")) {
            requireMethod(method, "GET");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "ok");
            respond(exchange, 200, body);
            return;
        }
        if (segments.size() == 1 && segments.get(0).equals("resource-pack")) {
            requireMethod(method, "GET");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("packs", cfg.resourcePacks());
            body.put("hash", null);
            body.put("required", false);
            respond(exchange, 200, body);
            return;
        }
        if (segments.size() == 4 && segments.get(0).equals("regions") && segments.get(3).equals("dimensions")) {
            requireMethod(method, "GET");
            UUID worldId = worldId(segments.get(1));
            String regionId = segments.get(2);
            Optional<Map<String, Object>> dims = join(onMain(() -> regionDimensions(worldId, regionId)),
                    cfg.requestTimeout(), "MAIN_THREAD_TIMEOUT");
            respond(exchange, 200, dims.orElseThrow(() -> notFound("REGION_NOT_FOUND",
                    "No region '" + regionId + "' in world " + worldId)));
            return;
        }
        if (segments.size() == 3 && segments.get(0).equals("regions") && segments.get(2).equals("dimensions")) {
            requireMethod(method, "POST");
            UUID worldId = worldId(segments.get(1));
            JsonObject body = readBody(exchange);
            List<String> ids = stringArray(body, "ids");
            if (ids == null) {
                throw badRequest("INVALID_BODY", "Body must be {\"ids\":[...]}");
            }
            if (ids.contains(null)) {
                throw badRequest("INVALID_BODY", "Ids must not contain null");
            }
            requireBatch(ids.size());
            Map<String, Map<String, Object>> dims = join(onMain(() -> regionDimensionsOf(worldId, ids)),
                    cfg.requestTimeout(), "MAIN_THREAD_TIMEOUT");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("regions", dims);
            respond(exchange, 200, out);
            return;
        }
        if (segments.size() == 4 && segments.get(0).equals("regions") && segments.get(3).equals("members")) {
            requireMethod(method, "GET");
            UUID worldId = worldId(segments.get(1));
            String regionId = segments.get(2);
            Optional<Map<String, Object>> members = join(onMain(() -> regionMembers(worldId, regionId)),
                    cfg.requestTimeout(), "MAIN_THREAD_TIMEOUT");
            respond(exchange, 200, members.orElseThrow(() -> notFound("REGION_NOT_FOUND",
                    "No region '" + regionId + "' in world " + worldId)));
            return;
        }
        if (segments.size() == 3 && segments.get(0).equals("regions") && segments.get(2).equals("at")) {
            requireMethod(method, "GET");
            UUID worldId = worldId(segments.get(1));
            Map<String, String> query = query(exchange.getRequestURI());
            int x = requiredCoordinate(query, "x");
            int z = requiredCoordinate(query, "z");
            Integer y = optionalCoordinate(query, "y");
            Optional<List<String>> regions = join(onMain(() -> regionsAt(worldId, x, y, z)),
                    cfg.requestTimeout(), "MAIN_THREAD_TIMEOUT");
            List<String> found = regions.orElseThrow(() -> notFound("WORLD_NOT_FOUND", "No region-managed world " + worldId));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("test", y == null ? "column" : "point");
            out.put("regions", found);
            respond(exchange, 200, out);
            return;
        }
        if (segments.size() == 3 && segments.get(0).equals("players") && segments.get(2).equals("name")) {
            requireMethod(method, "GET");
            UUID id = parseUuid(segments.get(1));
            Optional<String> name = join(playerNames.nameOf(id), cfg.requestTimeout(), "UPSTREAM_TIMEOUT");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", id.toString());
            out.put("name", name.orElse(null));
            respond(exchange, 200, out);
            return;
        }
        if (segments.size() == 2 && segments.get(0).equals("players") && segments.get(1).equals("names")) {
            requireMethod(method, "POST");
            JsonObject body = readBody(exchange);
            List<String> rawIds = stringArray(body, "ids");
            if (rawIds == null) {
                throw badRequest("INVALID_BODY", "Body must be {\"ids\":[...]}");
            }
            requireBatch(rawIds.size());
            List<UUID> ids = new ArrayList<>();
            for (String raw : rawIds) {
                ids.add(parseUuid(raw));
            }
            Map<UUID, Optional<String>> resolved = join(playerNames.namesOf(ids), cfg.requestTimeout(), "UPSTREAM_TIMEOUT");
            List<Map<String, Object>> players = new ArrayList<>();
            for (UUID id : ids) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", id.toString());
                item.put("name", resolved.getOrDefault(id, Optional.empty()).orElse(null));
                players.add(item);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("players", players);
            respond(exchange, 200, out);
            return;
        }
        if (segments.size() == 2 && segments.get(0).equals("players") && segments.get(1).equals("uuids")) {
            requireMethod(method, "POST");
            JsonObject body = readBody(exchange);
            List<String> names = stringArray(body, "names");
            if (names == null) {
                throw badRequest("INVALID_BODY", "Body must be {\"names\":[...]}");
            }
            if (names.contains(null)) {
                throw badRequest("INVALID_BODY", "Names must not contain null");
            }
            requireBatch(names.size());
            Map<String, Optional<UUID>> resolved = join(playerNames.uuidsOf(names), cfg.requestTimeout(), "UPSTREAM_TIMEOUT");
            List<Map<String, Object>> players = new ArrayList<>();
            for (String name : names) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", resolved.getOrDefault(name, Optional.empty()).map(UUID::toString).orElse(null));
                item.put("name", name);
                players.add(item);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("players", players);
            respond(exchange, 200, out);
            return;
        }
        if (segments.size() == 2 && segments.get(0).equals("accounts")
                && (segments.get(1).equals("names") || segments.get(1).equals("firms"))) {
            requireMethod(method, "POST");
            boolean firms = segments.get(1).equals("firms");
            JsonObject body = readBody(exchange);
            JsonElement idsElement = body.get("ids");
            if (idsElement == null || !idsElement.isJsonArray()) {
                throw badRequest("INVALID_BODY", "Body must be {\"ids\":[...]}");
            }
            JsonArray array = idsElement.getAsJsonArray();
            requireBatch(array.size());
            List<Integer> ids = new ArrayList<>();
            for (JsonElement element : array) {
                if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
                    throw badRequest("INVALID_ACCOUNT_ID", "Not an account id: " + element);
                }
                double value = element.getAsDouble();
                if (value != Math.rint(value) || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                    throw badRequest("INVALID_ACCOUNT_ID", "Not an account id: " + element);
                }
                ids.add((int) value);
            }
            Map<Integer, Optional<String>> resolved = join(firms ? accountNames.firmNamesOf(ids)
                    : accountNames.namesOf(ids), cfg.requestTimeout(), "UPSTREAM_TIMEOUT");
            List<Map<String, Object>> accounts = new ArrayList<>();
            for (int id : ids) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", id);
                item.put("name", resolved.getOrDefault(id, Optional.empty()).orElse(null));
                accounts.add(item);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("accounts", accounts);
            respond(exchange, 200, out);
            return;
        }
        throw notFound("NOT_FOUND", "No such endpoint: " + exchange.getRequestURI().getPath());
    }

    private static void requireMethod(String actual, String expected) {
        if (!actual.equalsIgnoreCase(expected)) {
            throw new ApiFailure(405, "METHOD_NOT_ALLOWED", "Use " + expected);
        }
    }

    private static List<String> segments(URI uri) {
        List<String> out = new ArrayList<>();
        for (String raw : uri.getRawPath().split("/")) {
            if (!raw.isEmpty()) {
                out.add(URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    private static Map<String, String> query(URI uri) {
        Map<String, String> out = new LinkedHashMap<>();
        String raw = uri.getRawQuery();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            String key = eq < 0 ? part : part.substring(0, eq);
            String value = eq < 0 ? "" : part.substring(eq + 1);
            out.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return out;
    }

    private JsonObject readBody(HttpExchange exchange) {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] bytes = in.readNBytes(1_048_577);
            if (bytes.length > 1_048_576) {
                throw badRequest("INVALID_BODY", "Body is too large");
            }
            JsonElement parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                throw badRequest("INVALID_BODY", "Body is not valid JSON for this route");
            }
            return parsed.getAsJsonObject();
        } catch (ApiFailure failure) {
            throw failure;
        } catch (Exception failure) {
            throw badRequest("INVALID_BODY", "Body is not valid JSON for this route");
        }
    }

    private static @Nullable List<String> stringArray(JsonObject body, String key) {
        JsonElement element = body.get(key);
        if (element == null || !element.isJsonArray()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray()) {
            if (item == null || item.isJsonNull()) {
                out.add(null);
            } else if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                out.add(item.getAsString());
            } else {
                out.add(item.toString());
            }
        }
        return out;
    }

    private static void requireBatch(int size) {
        if (size > MAX_BATCH) {
            throw badRequest("BATCH_TOO_LARGE", "At most " + MAX_BATCH + " entries per request");
        }
    }

    private static UUID worldId(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException failure) {
            throw badRequest("INVALID_WORLD_ID", "worldId must be a UUID: " + raw);
        }
    }

    private static UUID parseUuid(@Nullable String raw) {
        if (raw == null) {
            throw badRequest("INVALID_UUID", "Not a UUID: null");
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException failure) {
            throw badRequest("INVALID_UUID", "Not a UUID: " + raw);
        }
    }

    private static int requiredCoordinate(Map<String, String> query, String name) {
        String raw = query.get(name);
        if (raw == null || raw.isEmpty()) {
            throw badRequest("INVALID_COORDINATE", "Query parameter '" + name + "' is required and must be a block coordinate");
        }
        return parseCoordinate(name, raw);
    }

    private static @Nullable Integer optionalCoordinate(Map<String, String> query, String name) {
        String raw = query.get(name);
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        return parseCoordinate(name, raw);
    }

    private static int parseCoordinate(String name, String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException failure) {
            throw badRequest("INVALID_COORDINATE", "Query parameter '" + name + "' must be a whole block coordinate: '" + raw + "'");
        }
    }

    // =============================================================================================
    // WorldGuard reads (main thread)
    // =============================================================================================

    private <T> CompletableFuture<T> onMain(Supplier<T> work) {
        CompletableFuture<T> future = new CompletableFuture<>();
        realty.mainThread().execute(() -> {
            try {
                future.complete(work.get());
            } catch (Throwable failure) {
                future.completeExceptionally(failure);
            }
        });
        return future;
    }

    private @Nullable RegionManager manager(UUID worldId) {
        if (!RegionOps.worldGuardAvailable()) {
            return null;
        }
        MinecraftServer server = realty.currentServer();
        if (server == null) {
            return null;
        }
        ServerLevel level = RegionOps.levelForWorldId(server, worldId);
        return level == null ? null : WorldGuardBridge.manager(level);
    }

    private Optional<Map<String, Object>> regionDimensions(UUID worldId, String regionId) {
        RegionManager manager = manager(worldId);
        ProtectedRegion region = manager == null ? null : manager.getRegion(regionId);
        return region == null ? Optional.empty() : Optional.of(dimensionsOf(region));
    }

    private Map<String, Map<String, Object>> regionDimensionsOf(UUID worldId, Collection<String> regionIds) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        RegionManager manager = manager(worldId);
        if (manager == null) {
            return out;
        }
        for (String id : new LinkedHashSet<>(regionIds)) {
            ProtectedRegion region = manager.getRegion(id);
            if (region != null) {
                out.put(id, dimensionsOf(region));
            }
        }
        return out;
    }

    private static Map<String, Object> dimensionsOf(ProtectedRegion region) {
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> points = new ArrayList<>();
        if (region.getType() == RegionType.CUBOID) {
            out.put("shape", "CUBOID");
            addPoint(points, min.x(), min.z());
            addPoint(points, max.x(), min.z());
            addPoint(points, max.x(), max.z());
            addPoint(points, min.x(), max.z());
        } else {
            out.put("shape", "POLYGONAL");
            for (var point : region.getPoints()) {
                addPoint(points, point.x(), point.z());
            }
        }
        out.put("minY", min.y());
        out.put("maxY", max.y());
        out.put("priority", region.getPriority());
        out.put("points", points);
        return out;
    }

    private static void addPoint(List<Map<String, Object>> points, int x, int z) {
        for (Map<String, Object> existing : points) {
            if (Integer.valueOf(x).equals(existing.get("x")) && Integer.valueOf(z).equals(existing.get("z"))) {
                return;
            }
        }
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("x", x);
        point.put("z", z);
        points.add(point);
    }

    private Optional<Map<String, Object>> regionMembers(UUID worldId, String regionId) {
        RegionManager manager = manager(worldId);
        ProtectedRegion region = manager == null ? null : manager.getRegion(regionId);
        if (region == null) {
            return Optional.empty();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("owners", domain(region.getOwners().getUniqueIds(), region.getOwners().getPlayers(), region.getOwners().getGroups()));
        out.put("members", domain(region.getMembers().getUniqueIds(), region.getMembers().getPlayers(), region.getMembers().getGroups()));
        return Optional.of(out);
    }

    private static Map<String, Object> domain(Collection<UUID> ids, Collection<String> names, Collection<String> groups) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> idList = new ArrayList<>();
        for (UUID id : ids) {
            idList.add(id.toString());
        }
        out.put("playerIds", idList);
        out.put("playerNames", new ArrayList<>(names));
        out.put("groups", new ArrayList<>(groups));
        return out;
    }

    private Optional<List<String>> regionsAt(UUID worldId, int x, @Nullable Integer y, int z) {
        MinecraftServer server = realty.currentServer();
        if (server == null) {
            return Optional.empty();
        }
        ServerLevel level = RegionOps.levelForWorldId(server, worldId);
        RegionManager manager = level == null ? null : (RegionOps.worldGuardAvailable() ? WorldGuardBridge.manager(level) : null);
        if (manager == null) {
            return Optional.empty();
        }
        ApplicableRegionSet applicable = y == null
                ? manager.getApplicableRegions(new ProtectedCuboidRegion("realty_column_probe", true,
                BlockVector3.at(x, level.getMinBuildHeight(), z),
                BlockVector3.at(x, level.getMaxBuildHeight(), z)), RegionQuery.QueryOption.SORT)
                : manager.getApplicableRegions(BlockVector3.at(x, y, z), RegionQuery.QueryOption.SORT);
        List<String> matched = new ArrayList<>();
        for (ProtectedRegion region : applicable) {
            matched.add(region.getId());
        }
        return Optional.of(List.copyOf(matched));
    }

    // =============================================================================================
    // Responses and errors
    // =============================================================================================

    private static <T> T join(CompletableFuture<T> future, Duration timeout, String timeoutCode) {
        try {
            return future.orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof TimeoutException) {
                throw new ApiFailure(504, timeoutCode, "Did not answer within " + timeout.toMillis() + "ms");
            }
            throw new ApiFailure(500, "INTERNAL_ERROR", "An unexpected error occurred");
        }
    }

    private static ApiFailure badRequest(String code, String message) {
        return new ApiFailure(400, code, message);
    }

    private static ApiFailure notFound(String code, String message) {
        return new ApiFailure(404, code, message);
    }

    private static Map<String, Object> error(String code, String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", code);
        out.put("message", message);
        return out;
    }

    private void respond(HttpExchange exchange, int status, Object body) {
        try {
            byte[] bytes = gson.toJson(body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IOException failure) {
            realty.logger().log(Level.FINE, "query-service: could not write response", failure);
        }
    }

    private static final class ApiFailure extends RuntimeException {
        final int status;
        final String code;

        ApiFailure(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    private record Running(HttpServer server, ExecutorService executor, Config config) {
        void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    // =============================================================================================
    // Name services
    // =============================================================================================

    /** Player names from the server's online players and profile cache (plus Treasury's known-player lookup). */
    public final class NeoForgePlayerNameService implements PlayerNameService {

        @Override
        public @NotNull CompletableFuture<Optional<String>> nameOf(@NotNull UUID id) {
            return CompletableFuture.completedFuture(Optional.ofNullable(nameNow(id)));
        }

        @Override
        public @NotNull CompletableFuture<Optional<UUID>> uuidOf(@NotNull String name) {
            return CompletableFuture.completedFuture(Optional.ofNullable(uuidNow(name)));
        }

        private @Nullable String nameNow(UUID id) {
            MinecraftServer server = realty.currentServer();
            if (server != null) {
                var online = server.getPlayerList().getPlayer(id);
                if (online != null) {
                    return online.getName().getString();
                }
                try {
                    var cache = server.getProfileCache();
                    if (cache != null) {
                        var profile = cache.get(id);
                        if (profile.isPresent() && profile.get().getName() != null) {
                            return profile.get().getName();
                        }
                    }
                } catch (RuntimeException ignored) {
                    // fall through
                }
            }
            return null;
        }

        private @Nullable UUID uuidNow(String name) {
            MinecraftServer server = realty.currentServer();
            if (server != null) {
                var online = server.getPlayerList().getPlayerByName(name);
                if (online != null) {
                    return online.getUUID();
                }
                try {
                    var cache = server.getProfileCache();
                    if (cache != null) {
                        var profile = cache.get(name);
                        if (profile.isPresent() && profile.get().getId() != null) {
                            return profile.get().getId();
                        }
                    }
                } catch (RuntimeException ignored) {
                    // fall through
                }
            }
            TreasuryApi treasury = realty.treasury();
            if (treasury != null) {
                try {
                    UUID known = treasury.resolveKnownPlayerUuid(name);
                    if (known != null) {
                        return known;
                    }
                } catch (RuntimeException ignored) {
                    // fall through
                }
            }
            return null;
        }
    }

    /** Account names from Treasury and firm names from Business, read on the database executor. */
    public static final class NeoForgeAccountNameService implements AccountNameService {

        private final Realty realty;

        public NeoForgeAccountNameService(Realty realty) {
            this.realty = realty;
        }

        @Override
        public @NotNull CompletableFuture<Optional<String>> nameOf(int accountId) {
            return CompletableFuture.supplyAsync(() -> {
                TreasuryApi treasury = realty.treasury();
                if (treasury == null) {
                    return Optional.empty();
                }
                try {
                    Account account = treasury.getAccountById(accountId);
                    return Optional.ofNullable(account == null ? null : account.getDisplayName());
                } catch (RuntimeException failure) {
                    return Optional.empty();
                }
            }, realty.executors().dbExec());
        }

        @Override
        public @NotNull CompletableFuture<Optional<String>> firmNameOf(int accountId) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return realty.firmStaff().name(accountId);
                } catch (RuntimeException | LinkageError failure) {
                    return Optional.empty();
                }
            }, realty.executors().dbExec());
        }
    }
}
