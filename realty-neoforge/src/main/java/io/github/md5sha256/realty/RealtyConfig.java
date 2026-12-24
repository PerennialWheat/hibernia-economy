package io.github.md5sha256.realty;

import org.jetbrains.annotations.NotNull;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * NeoForge-side configuration at {@code config/realty/config.yml}. Seeded from the bundled
 * template on first start and reloadable through {@code /realty reload}.
 */
public final class RealtyConfig {

    public record Database(String host, int port, String database, String username, String password,
                           String urlOverride) {
        public @NotNull String jdbcUrl() {
            if (urlOverride != null && !urlOverride.isBlank()) {
                return urlOverride.trim();
            }
            return "mariadb://" + host + ":" + port + "/" + database;
        }

        public @NotNull DatabaseSettings toSettings() {
            return new DatabaseSettings(jdbcUrl(), username, password);
        }
    }

    public record Defaults(String freeholdAuthority, String leaseholdLandlord, double leaseholdPrice,
                           long leaseholdDurationSeconds, int maxRenewals, long offerPaymentDurationSeconds) {
    }

    public record Auction(long bidDurationSeconds, long paymentDurationSeconds, double defaultMinBid,
                          double defaultMinStep) {
    }

    public record Regions(int fallbackBoxSize) {
    }

    private final Path file;
    private volatile Database database;
    private volatile Defaults defaults;
    private volatile boolean holdingEnabled;
    private volatile Auction auction;
    private volatile Regions regions;
    private volatile int sweepIntervalTicks;

    private RealtyConfig(@NotNull Path file) {
        this.file = file;
    }

    /** Seeds the file from the bundled template when absent and loads it. */
    public static @NotNull RealtyConfig load(@NotNull Path configDir) throws IOException {
        Files.createDirectories(configDir);
        Path file = configDir.resolve("config.yml");
        if (Files.notExists(file)) {
            try (InputStream in = RealtyConfig.class.getResourceAsStream("/config.yml")) {
                if (in == null) {
                    throw new IOException("Bundled config.yml template is missing from the Realty jar");
                }
                Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        RealtyConfig config = new RealtyConfig(file);
        config.reload();
        return config;
    }

    public synchronized void reload() throws IOException {
        ConfigurationNode root = YamlConfigurationLoader.builder().path(file).build().load();
        ConfigurationNode db = root.node("database");
        this.database = new Database(
                db.node("host").getString("127.0.0.1"),
                db.node("port").getInt(3306),
                db.node("database").getString("treasury"),
                db.node("username").getString("treasury"),
                db.node("password").getString("CHANGE_ME"),
                db.node("url").getString("")
        );
        ConfigurationNode def = root.node("defaults");
        this.defaults = new Defaults(
                def.node("freehold-authority").getString("gov:DCGovernment"),
                def.node("leasehold-landlord").getString("gov:DCGovernment"),
                def.node("leasehold-price").getDouble(1000.0),
                def.node("leasehold-duration-seconds").getLong(2592000L),
                def.node("max-renewals").getInt(-1),
                def.node("offer-payment-duration-seconds").getLong(86400L)
        );
        this.holdingEnabled = root.node("holding", "enabled").getBoolean(true);
        ConfigurationNode auc = root.node("auction");
        this.auction = new Auction(
                auc.node("bid-duration-seconds").getLong(604800L),
                auc.node("payment-duration-seconds").getLong(259200L),
                auc.node("default-min-bid").getDouble(100.0),
                auc.node("default-min-step").getDouble(10.0)
        );
        this.regions = new Regions(Math.max(1, root.node("regions", "fallback-box-size").getInt(10)));
        this.sweepIntervalTicks = Math.max(0, root.node("settlement", "sweep-interval-ticks").getInt(200));
    }

    public @NotNull Database database() {
        return database;
    }

    public @NotNull Defaults defaults() {
        return defaults;
    }

    public boolean holdingEnabled() {
        return holdingEnabled;
    }

    public @NotNull Auction auction() {
        return auction;
    }

    public @NotNull Regions regions() {
        return regions;
    }

    public int sweepIntervalTicks() {
        return sweepIntervalTicks;
    }

    public @NotNull Path file() {
        return file;
    }
}
