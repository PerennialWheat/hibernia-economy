package io.github.md5sha256.realty;

import io.github.md5sha256.realty.api.DateTimeFormatters;
import io.github.md5sha256.realty.api.LevyCatalog;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.database.Database;
import io.github.md5sha256.realty.database.RealtyBackendImpl;
import io.github.md5sha256.realty.database.maria.MariaDatabase;
import io.github.md5sha256.realty.database.maria.MariaSchemaMigrator;
import io.github.md5sha256.realty.database.migration.MigrationStep;
import io.github.md5sha256.realty.neoforge.EconomyService;
import io.github.md5sha256.realty.neoforge.PartyNames;
import io.github.md5sha256.realty.neoforge.RealtyCommands;
import io.github.md5sha256.realty.neoforge.RegionOps;
import io.github.md5sha256.realty.neoforge.Sweeper;
import io.github.md5sha256.realty.neoforge.TreasuryBridge;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * NeoForge entry point for Realty. Replaces the Paper {@code JavaPlugin} lifecycle: the mod
 * constructor loads {@code config/realty/config.yml}, extracts the backend's SQL migrations into
 * {@code config/realty/migrations}, migrates the MariaDB schema, builds the platform-neutral
 * {@link RealtyBackendImpl} and exposes it through {@link #backend()} / {@link #api()}.
 */
@Mod(Realty.MOD_ID)
public class Realty {

    public static final String MOD_ID = "realty";
    public static final String VERSION = "1.0.0-neoforge";

    private static volatile Realty instance;

    private final Logger logger = Logger.getLogger("Realty");
    private final PartyNames partyNames = new PartyNames();
    private final Sweeper sweeper;
    private volatile RealtyConfig config;
    private volatile MariaDatabase database;
    private volatile RealtyBackendImpl backend;
    private volatile EconomyService economy;
    private volatile boolean ready;

    public Realty(IEventBus modEventBus) {
        instance = this;
        this.sweeper = new Sweeper(this, logger);
        Path configDir = FMLPaths.CONFIGDIR.get().resolve(MOD_ID);
        try {
            this.config = RealtyConfig.load(configDir);
            initializeBackend(configDir);
        } catch (Throwable failure) {
            this.ready = false;
            logger.log(Level.SEVERE, "Realty failed to start; fix the database configuration and restart "
                    + "(or run /realty reload). Commands will report that the backend is unavailable.", failure);
        }
        logOptionalMods();
        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
    }

    private synchronized void initializeBackend(@NotNull Path configDir) throws IOException, SQLException {
        String configuredPassword = config.database().password();
        if (configuredPassword == null || configuredPassword.isBlank()
                || configuredPassword.equalsIgnoreCase("CHANGE_ME")
                || configuredPassword.equalsIgnoreCase("changeme")
                || configuredPassword.equalsIgnoreCase("password")) {
            throw new IllegalStateException("Refusing to start Realty: database.password in " + config.file()
                    + " is still the placeholder default. Set the real MariaDB credentials (and any other "
                    + "database settings) in config/realty/config.yml, then restart the server or run /realty reload.");
        }
        Path migrationsDir = configDir.resolve("migrations");
        copyMigrations(migrationsDir);
        DatabaseSettings settings = config.database().toSettings();
        MariaDatabase maria = new MariaDatabase(settings, logger);
        try {
            maria.initializeSchema(migrationsDir);
        } catch (IOException | SQLException | RuntimeException failure) {
            maria.close();
            throw failure;
        }
        this.database = maria;
        RealtyConfig currentConfig = this.config;
        this.backend = new RealtyBackendImpl(
                maria,
                party -> CompletableFuture.completedFuture(partyNames.display(party)),
                DateTimeFormatters.DATE_TIME::format,
                () -> currentConfig.defaults().offerPaymentDurationSeconds(),
                () -> LevyCatalog.EMPTY,
                () -> currentConfig.holdingEnabled() && economy != null && economy.holdingUsable(),
                logger
        );
        this.economy = new EconomyService(this.backend, currentConfig.holdingEnabled(), logger);
        this.ready = true;
        logger.info("Realty backend ready (database " + currentConfig.database().jdbcUrl() + ", "
                + (economy.available() ? "Treasury economy connected" : "Treasury economy NOT available yet")
                + ").");
    }

    private void logOptionalMods() {
        if (!RegionOps.worldGuardAvailable()) {
            logger.warning("WorldGuard mod is not loaded: Realty's WorldGuard commands (create, register, delete, "
                    + "teleport) and WorldGuard ownership sync are disabled. Regions registered in the database "
                    + "can still be inspected and traded.");
        }
        if (!RegionOps.worldEditAvailable()) {
            logger.info("WorldEdit mod is not loaded: /realty create uses a fallback box around the player "
                    + "instead of a WorldEdit selection.");
        }
        if (!net.neoforged.fml.ModList.get().isLoaded("business")) {
            logger.info("Business mod is not loaded: business firm names and business parties are unavailable.");
        }
        if (!net.neoforged.fml.ModList.get().isLoaded("luckperms")) {
            logger.info("LuckPerms mod is not loaded: operator permission level checks are used for admin commands.");
        }
    }

    /** Copies every backend migration from the mod jar into {@code config/realty/migrations} if absent. */
    private void copyMigrations(@NotNull Path migrationsDir) throws IOException {
        Files.createDirectories(migrationsDir);
        for (MigrationStep step : MariaSchemaMigrator.defaultMigrations()) {
            Path target = migrationsDir.resolve(step.resourcePath());
            if (Files.notExists(target)) {
                String resource = "/sql/migrations/" + step.resourcePath();
                try (InputStream in = Realty.class.getResourceAsStream(resource)) {
                    if (in == null) {
                        throw new IOException("Bundled migration is missing from the Realty jar: " + resource);
                    }
                    Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // --- Static API for Business / TreasuryAPI reflection and commands ---

    public static @Nullable Realty instance() {
        return instance;
    }

    /** The live Realty backend, or null while Realty is not ready. Used reflectively by Business. */
    public static @Nullable RealtyBackend backend() {
        Realty current = instance;
        return current == null ? null : current.backend;
    }

    /** Alias of {@link #backend()} for integrations that look for an {@code api()} accessor. */
    public static @Nullable RealtyBackend api() {
        return backend();
    }

    public static @NotNull String version() {
        return VERSION;
    }

    // --- Instance accessors ---

    public boolean ready() {
        return ready && backend != null;
    }

    public @NotNull RealtyConfig config() {
        return config;
    }

    public @Nullable Database database() {
        return database;
    }

    public @Nullable RealtyBackendImpl backendImpl() {
        return backend;
    }

    public @Nullable EconomyService economy() {
        return economy;
    }

    public @NotNull PartyNames partyNames() {
        return partyNames;
    }

    public @NotNull Logger logger() {
        return logger;
    }

    /** Reloads config.yml; also retries backend startup if the initial startup failed. */
    public synchronized String reload() {
        try {
            if (config == null) {
                config = RealtyConfig.load(FMLPaths.CONFIGDIR.get().resolve(MOD_ID));
            } else {
                config.reload();
            }
            if (backend == null) {
                initializeBackend(FMLPaths.CONFIGDIR.get().resolve(MOD_ID));
                MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
                if (server != null) {
                    partyNames.attach(server, backend);
                }
                return "Configuration reloaded and backend started.";
            }
            TreasuryBridge.reset();
            return "Configuration reloaded. Database connection changes take effect after a restart.";
        } catch (Throwable failure) {
            logger.log(Level.SEVERE, "Realty reload failed", failure);
            return "Reload failed: " + failure.getMessage();
        }
    }

    // --- Lifecycle events ---

    private void onRegisterCommands(RegisterCommandsEvent event) {
        new RealtyCommands(this).register(event.getDispatcher());
    }

    private void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (backend != null) {
            partyNames.attach(server, backend);
        }
        if (database != null) {
            RegionOps.syncWorlds(database, server);
        }
        if (config != null) {
            sweeper.start(server, config.sweepIntervalTicks());
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {
        sweeper.stop();
        MariaDatabase maria = this.database;
        if (maria != null) {
            try {
                maria.close();
            } catch (RuntimeException failure) {
                logger.log(Level.FINE, "Error closing Realty database", failure);
            }
        }
        this.database = null;
        TreasuryBridge.reset();
    }
}
