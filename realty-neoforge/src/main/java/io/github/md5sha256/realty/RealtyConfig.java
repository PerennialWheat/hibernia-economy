package io.github.md5sha256.realty;

import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.settings.ConfigDefaults;
import io.github.md5sha256.realty.settings.FeeSettings;
import io.github.md5sha256.realty.settings.RegionProfileSettings;
import io.github.md5sha256.realty.settings.RegionTagSettings;
import io.github.md5sha256.realty.settings.RealtyTags;
import io.github.md5sha256.realty.settings.Settings;
import io.github.md5sha256.realty.settings.TaxSettings;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.serialize.SerializationException;
import org.spongepowered.configurate.serialize.TypeSerializer;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * NeoForge-side configuration under {@code config/realty/}. {@code config.yml} keeps the
 * deployment settings (database, holding, auction defaults, regions, settlement); the operator
 * files from upstream Realty ({@code settings.yml}, {@code fees.yml}, {@code taxes.yml},
 * {@code profiles.yml}, {@code region-tags.yml}, {@code messages.yml}) are seeded from the bundled
 * templates and reloaded through {@code /realty reload}.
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

    /**
     * Legacy defaults kept in config.yml for the optional create arguments (upstream requires them
     * explicitly). Default parties from settings.yml take precedence when they resolve.
     */
    public record Defaults(String freeholdAuthority, String leaseholdLandlord, double leaseholdPrice,
                           long leaseholdDurationSeconds, int maxRenewals, long offerPaymentDurationSeconds) {
    }

    public record Auction(long bidDurationSeconds, long paymentDurationSeconds, double defaultMinBid,
                          double defaultMinStep) {
    }

    public record Regions(int fallbackBoxSize) {
    }

    /** Configurate serializer for MiniMessage {@link Component} values (tags' display names). */
    public static final class ComponentSerializer implements TypeSerializer<Component> {
        public static final ComponentSerializer INSTANCE = new ComponentSerializer();

        @Override
        public Component deserialize(@NotNull Type type, @NotNull ConfigurationNode node)
                throws SerializationException {
            String raw = node.getString();
            if (raw == null) {
                return null;
            }
            try {
                return MiniMessage.miniMessage().deserialize(raw);
            } catch (RuntimeException ex) {
                throw new SerializationException(node, type, "Invalid MiniMessage: " + ex.getMessage(), ex);
            }
        }

        @Override
        public void serialize(@NotNull Type type, Component value, @NotNull ConfigurationNode node)
                throws SerializationException {
            if (value == null) {
                node.raw(null);
                return;
            }
            node.set(MiniMessage.miniMessage().serialize(value));
        }
    }

    /** Configurate serializer for {@link SimpleDateFormat} values (settings.yml date-format). */
    public static final class DateFormatSerializer implements TypeSerializer<SimpleDateFormat> {
        public static final DateFormatSerializer INSTANCE = new DateFormatSerializer();

        @Override
        public SimpleDateFormat deserialize(@NotNull Type type, @NotNull ConfigurationNode node)
                throws SerializationException {
            String raw = node.getString();
            if (raw == null) {
                return null;
            }
            try {
                return new SimpleDateFormat(raw);
            } catch (IllegalArgumentException ex) {
                throw new SerializationException(node, type, "Invalid date format: " + ex.getMessage(), ex);
            }
        }

        @Override
        public void serialize(@NotNull Type type, SimpleDateFormat value, @NotNull ConfigurationNode node)
                throws SerializationException {
            node.set(value == null ? null : value.toPattern());
        }
    }

    private final Path configDir;
    private final Path file;
    private final MessageContainer messages = new MessageContainer();
    private volatile Database database;
    private volatile Defaults defaults;
    private volatile boolean holdingEnabled;
    private volatile Auction auction;
    private volatile Regions regions;
    private volatile int sweepIntervalTicks;
    private volatile Settings settings;
    private volatile RegionProfileSettings regionProfileSettings;
    private volatile RealtyTags realtyTags;
    private volatile TaxSettings taxSettings;
    private volatile FeeSettings feeSettings;

    private RealtyConfig(@NotNull Path configDir, @NotNull Path file) {
        this.configDir = configDir;
        this.file = file;
    }

    /** Seeds missing files from the bundled templates and loads every config file. */
    public static @NotNull RealtyConfig load(@NotNull Path configDir) throws IOException {
        Files.createDirectories(configDir);
        Files.createDirectories(configDir.resolve("defaults"));
        Path file = configDir.resolve("config.yml");
        seed(configDir, "config.yml", "config.yml");
        seed(configDir, "settings.yml", "settings.yml");
        seed(configDir, "fees.yml", "fees.yml");
        seed(configDir, "taxes.yml", "taxes.yml");
        seed(configDir, "profiles.yml", "profiles.yml");
        seed(configDir, "region-tags.yml", "region-tags.yml");
        seed(configDir, "messages.yml", "messages.yml");
        for (String template : List.of("messages.yml", "settings.yml", "profiles.yml", "taxes.yml",
                "fees.yml", "region-tags.yml")) {
            copyTemplate(configDir, template, "defaults/default-" + template);
        }
        RealtyConfig config = new RealtyConfig(configDir, file);
        config.reload();
        return config;
    }

    private static void seed(@NotNull Path configDir, @NotNull String resource, @NotNull String fileName)
            throws IOException {
        Path target = configDir.resolve(fileName);
        if (Files.notExists(target)) {
            copyTemplate(configDir, resource, fileName);
        }
    }

    private static void copyTemplate(@NotNull Path configDir, @NotNull String resource, @NotNull String targetName)
            throws IOException {
        Path target = configDir.resolve(targetName);
        Files.createDirectories(target.getParent());
        try (InputStream in = RealtyConfig.class.getResourceAsStream("/" + resource)) {
            if (in == null) {
                return;
            }
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public synchronized void reload() throws IOException {
        ConfigurationNode root = loader().path(file).build().load();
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

        ConfigurationNode settingsRoot = merged("settings.yml", ConfigDefaults::mergeTopLevelKeys);
        this.settings = settingsRoot.get(Settings.class);
        if (this.settings == null) {
            throw new IOException("settings.yml could not be read");
        }
        this.regionProfileSettings = merged("profiles.yml", ConfigurationNode::mergeFrom).get(RegionProfileSettings.class);
        RegionTagSettings tags = merged("region-tags.yml", ConfigurationNode::mergeFrom).get(RegionTagSettings.class);
        this.realtyTags = new RealtyTags(tags == null ? new RegionTagSettings(List.of()) : tags);
        this.taxSettings = merged("taxes.yml", ConfigurationNode::mergeFrom).get(TaxSettings.class);
        if (this.taxSettings == null) {
            this.taxSettings = new TaxSettings(true, "DCGovernment", List.of(), null, List.of(), List.of());
        }
        this.feeSettings = merged("fees.yml", ConfigurationNode::mergeFrom).get(FeeSettings.class);
        if (this.feeSettings == null) {
            this.feeSettings = new FeeSettings(List.of());
        }
        ConfigurationNode messagesRoot = merged("messages.yml", ConfigDefaults::mergeEveryKey);
        this.messages.load(messagesRoot);
    }

    /** Loads {@code fileName} from the config dir, adding any key the bundled default has and it lacks. */
    private @NotNull ConfigurationNode merged(@NotNull String fileName,
                                              @NotNull BiConsumer<ConfigurationNode, ConfigurationNode> merge)
            throws IOException {
        Path target = configDir.resolve(fileName);
        YamlConfigurationLoader existingLoader = loader().path(target).build();
        ConfigurationNode existing = existingLoader.load();
        try (InputStream defaultsStream = RealtyConfig.class.getResourceAsStream("/" + fileName)) {
            if (defaultsStream != null) {
                ConfigurationNode defaults = loader()
                        .source(() -> new BufferedReader(new InputStreamReader(defaultsStream, StandardCharsets.UTF_8)))
                        .build()
                        .load();
                merge.accept(existing, defaults);
            }
        }
        return existing;
    }

    private static @NotNull YamlConfigurationLoader.Builder loader() {
        return YamlConfigurationLoader.builder()
                .defaultOptions(options -> options.serializers(builder -> builder
                        .register(Component.class, ComponentSerializer.INSTANCE)
                        .register(SimpleDateFormat.class, DateFormatSerializer.INSTANCE)))
                .nodeStyle(NodeStyle.BLOCK);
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

    public @NotNull Settings settings() {
        return settings;
    }

    public @NotNull RegionProfileSettings regionProfileSettings() {
        return regionProfileSettings;
    }

    public @NotNull RealtyTags realtyTags() {
        return realtyTags;
    }

    public @NotNull TaxSettings taxSettings() {
        return taxSettings;
    }

    public @NotNull FeeSettings feeSettings() {
        return feeSettings;
    }

    public @NotNull MessageContainer messages() {
        return messages;
    }

    public @NotNull Path file() {
        return file;
    }
}
