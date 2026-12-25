package io.github.md5sha256.realty;

import io.github.md5sha256.realty.api.DateTimeFormatters;
import io.github.md5sha256.realty.api.ExecutorState;
import io.github.md5sha256.realty.api.LevyCatalog;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.database.Database;
import io.github.md5sha256.realty.database.RealtyBackendImpl;
import io.github.md5sha256.realty.database.maria.MariaDatabase;
import io.github.md5sha256.realty.database.maria.MariaSchemaMigrator;
import io.github.md5sha256.realty.database.migration.MigrationStep;
import io.github.md5sha256.realty.economy.HoldingAccount;
import io.github.md5sha256.realty.event.RealtyEvents;
import io.github.md5sha256.realty.fees.ConfiguredLevyCatalog;
import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.neoforge.ActorContexts;
import io.github.md5sha256.realty.neoforge.Deadlines;
import io.github.md5sha256.realty.neoforge.EconomyService;
import io.github.md5sha256.realty.neoforge.FirmClosureService;
import io.github.md5sha256.realty.neoforge.FirmLookupImpl;
import io.github.md5sha256.realty.neoforge.FirmStaffImpl;
import io.github.md5sha256.realty.neoforge.MainThreadExecutor;
import io.github.md5sha256.realty.neoforge.MainThreadTickScheduler;
import io.github.md5sha256.realty.neoforge.NotificationService;
import io.github.md5sha256.realty.neoforge.PartyNames;
import io.github.md5sha256.realty.neoforge.PlotAccessService;
import io.github.md5sha256.realty.neoforge.ProfileApplicator;
import io.github.md5sha256.realty.neoforge.PropertyTaxService;
import io.github.md5sha256.realty.neoforge.QueryService;
import io.github.md5sha256.realty.neoforge.RealtyCommands;
import io.github.md5sha256.realty.neoforge.RealtyListeners;
import io.github.md5sha256.realty.neoforge.RegionOps;
import io.github.md5sha256.realty.neoforge.RegionProfileService;
import io.github.md5sha256.realty.neoforge.SignService;
import io.github.md5sha256.realty.neoforge.SubregionWandService;
import io.github.md5sha256.realty.neoforge.Sweeper;
import io.github.md5sha256.realty.neoforge.TreasuryBridge;
import io.github.md5sha256.realty.party.FirmLookup;
import io.github.md5sha256.realty.party.FirmStaff;
import io.github.md5sha256.realty.party.PartyResolver;
import io.github.md5sha256.realty.party.PartyType;
import io.github.md5sha256.realty.schematic.CaptureCooldown;
import io.github.md5sha256.realty.schematic.CaptureRegistry;
import io.github.md5sha256.realty.settings.DefaultParties;
import io.github.md5sha256.realty.settings.PartySetting;
import io.github.md5sha256.realty.settings.Settings;
import io.github.md5sha256.realty.util.NewestWins;
import io.paradaux.treasury.api.TreasuryApi;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * NeoForge entry point for Realty. Replaces the Paper {@code JavaPlugin} lifecycle: the mod
 * constructor loads {@code config/realty/} configuration, extracts the backend's SQL migrations into
 * {@code config/realty/migrations}, migrates the MariaDB schema, builds the platform-neutral
 * {@link RealtyBackendImpl} and wires the NeoForge glue services (economy, parties, plot access,
 * profiles, signs, notifications, property tax, commands).
 */
@Mod(Realty.MOD_ID)
public class Realty {

    public static final String MOD_ID = "realty";
    public static final String VERSION = "1.0.0-neoforge";
    public static final Logger LOGGER = Logger.getLogger("Realty");

    private static volatile Realty instance;

    private final Logger logger = LOGGER;
    private final Path configDir;
    private final MainThreadExecutor mainThread = new MainThreadExecutor();
    private final ExecutorState executors;
    private final RealtyEvents events = new RealtyEvents();
    private final PartyNames partyNames = new PartyNames();
    private final SubregionWandService subregionWand = new SubregionWandService();
    private final FirmLookup firmLookup = new FirmLookupImpl();
    private final FirmStaff firmStaff = new FirmStaffImpl();
    private final AtomicReference<LevyCatalog> levyCatalog = new AtomicReference<>(LevyCatalog.EMPTY);
    private final AtomicReference<DefaultParties> defaultParties = new AtomicReference<>(DefaultParties.unresolved());
    private final NewestWins levyCompiles = new NewestWins();
    private final NewestWins defaultPartyResolutions = new NewestWins();
    private final CaptureCooldown captureCooldown = new CaptureCooldown(java.time.Instant::now);
    private final CaptureRegistry captureRegistry = new CaptureRegistry();
    private final MainThreadTickScheduler tickScheduler = new MainThreadTickScheduler(mainThread);

    private final Sweeper sweeper;
    private volatile RealtyConfig config;
    private volatile RealtyConfig.Database activeDatabase;
    private volatile MariaDatabase database;
    private volatile RealtyBackendImpl backend;
    private volatile EconomyService economy;
    private volatile ActorContexts actors;
    private volatile RegionProfileService regionProfiles;
    private volatile SignService signs;
    private volatile ProfileApplicator profiles;
    private volatile PlotAccessService plotAccess;
    private volatile FirmClosureService firmClosure;
    private volatile NotificationService notifications;
    private volatile QueryService queryService;
    private volatile PartyResolver partyResolver;
    private volatile RealtyListeners listeners;
    private volatile boolean ready;
    private volatile boolean taxRegistered;

    public Realty(IEventBus modEventBus) {
        instance = this;
        this.configDir = FMLPaths.CONFIGDIR.get().resolve(MOD_ID);
        this.mainThread.attach(null);
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "Realty-Worker-" + WORKER_IDS.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        ExecutorService dbExec = Executors.newFixedThreadPool(4, threadFactory);
        ExecutorService networkExec = Executors.newCachedThreadPool(threadFactory);
        this.executors = new ExecutorState(mainThread, dbExec, networkExec);
        this.sweeper = new Sweeper(this, logger);
        try {
            this.config = RealtyConfig.load(configDir);
            this.regionProfiles = new RegionProfileService(logger);
            this.regionProfiles.configure(config.regionProfileSettings());
            this.signs = new SignService(this);
            this.profiles = new ProfileApplicator(this);
            this.plotAccess = new PlotAccessService(this);
            this.firmClosure = new FirmClosureService(this);
            this.notifications = new NotificationService(this);
            initializeBackend(configDir);
            this.queryService = new QueryService(this, configDir);
        } catch (Throwable failure) {
            this.ready = false;
            logger.log(Level.SEVERE, "Realty failed to start; fix the configuration and restart "
                    + "(or run /realty reload). Commands will report that the backend is unavailable.", failure);
        }
        logOptionalMods();
        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
    }

    private static final AtomicInteger WORKER_IDS = new AtomicInteger();

    private synchronized void initializeBackend(@NotNull Path configDir) throws IOException, SQLException {
        RealtyConfig currentConfig = this.config;
        MariaDatabase maria = openDatabase(configDir, currentConfig);
        RealtyBackendImpl newBackend;
        try {
            newBackend = buildBackend(maria, currentConfig);
        } catch (Throwable failure) {
            maria.close();
            throw failure;
        }
        TreasuryBridge.reset();
        this.database = maria;
        this.backend = newBackend;
        this.activeDatabase = currentConfig.database();
        this.economy = new EconomyService(newBackend, currentConfig.holdingEnabled(), events, logger);
        this.actors = new ActorContexts(this::treasury, () -> this.config.settings(), newBackend);
        if (this.notifications == null) {
            this.notifications = new NotificationService(this);
        }
        this.ready = true;
        logger.info("Realty backend ready (database " + currentConfig.database().jdbcUrl() + ", "
                + (economy.available() ? "Treasury economy connected" : "Treasury economy NOT available yet")
                + ").");
    }

    /** Opens a migrated database connection for the settings currently in {@code currentConfig}. */
    private @NotNull MariaDatabase openDatabase(@NotNull Path configDir, @NotNull RealtyConfig currentConfig)
            throws IOException, SQLException {
        String configuredPassword = currentConfig.database().password();
        if (configuredPassword == null || configuredPassword.isBlank()
                || configuredPassword.equalsIgnoreCase("CHANGE_ME")
                || configuredPassword.equalsIgnoreCase("changeme")
                || configuredPassword.equalsIgnoreCase("password")) {
            throw new IllegalStateException("Refusing to start Realty: database.password in " + currentConfig.file()
                    + " is still the placeholder default. Set the real MariaDB credentials (and any other "
                    + "database settings) in config/realty/config.yml, then restart the server or run /realty reload.");
        }
        Path migrationsDir = configDir.resolve("migrations");
        copyMigrations(migrationsDir);
        DatabaseSettings settings = currentConfig.database().toSettings();
        MariaDatabase maria = new MariaDatabase(settings, logger);
        try {
            maria.initializeSchema(migrationsDir);
        } catch (IOException | SQLException | RuntimeException failure) {
            maria.close();
            throw failure;
        }
        return maria;
    }

    private @NotNull RealtyBackendImpl buildBackend(@NotNull MariaDatabase maria, @NotNull RealtyConfig currentConfig) {
        return new RealtyBackendImpl(
                maria,
                party -> CompletableFuture.completedFuture(partyNames.display(party)),
                dateTime -> Deadlines.format(currentConfig.settings().dateFormat(), dateTime),
                () -> currentConfig.settings().offerPaymentDurationSeconds(),
                this.levyCatalog::get,
                () -> {
                    EconomyService currentEconomy = this.economy;
                    return currentEconomy != null && currentEconomy.holdingUsable();
                },
                logger
        );
    }

    /** Opens the newly configured database and swaps the backend over only after it is ready. */
    private synchronized void switchDatabase(@NotNull Path configDir, @NotNull RealtyConfig.Database wanted)
            throws IOException, SQLException {
        MariaDatabase maria = openDatabase(configDir, config);
        RealtyBackendImpl newBackend;
        try {
            newBackend = buildBackend(maria, config);
        } catch (Throwable failure) {
            maria.close();
            throw failure;
        }
        TreasuryBridge.reset();
        MariaDatabase oldDatabase = this.database;
        this.database = maria;
        this.backend = newBackend;
        this.activeDatabase = wanted;
        this.economy = new EconomyService(newBackend, config.holdingEnabled(), events, logger);
        this.actors = new ActorContexts(this::treasury, () -> this.config.settings(), newBackend);
        this.ready = true;
        if (oldDatabase != null) {
            try {
                oldDatabase.close();
            } catch (RuntimeException failure) {
                logger.log(Level.FINE, "Error closing the previous Realty database connection", failure);
            }
        }
        logger.info("Realty database connection switched (database " + wanted.jdbcUrl() + ", "
                + (economy.available() ? "Treasury economy connected" : "Treasury economy NOT available yet")
                + ").");
    }

    private void logOptionalMods() {
        if (!RegionOps.worldGuardAvailable()) {
            logger.warning("WorldGuard mod is not loaded: Realty's WorldGuard commands and ownership sync are disabled.");
        }
        if (!RegionOps.worldEditAvailable()) {
            logger.info("WorldEdit mod is not loaded: /realty create uses a fallback box around the player.");
        }
        if (!net.neoforged.fml.ModList.get().isLoaded("business")) {
            logger.info("Business mod is not loaded: business firm names and firm parties are unavailable.");
        }
        if (!net.neoforged.fml.ModList.get().isLoaded("luckperms")) {
            logger.info("LuckPerms mod is not loaded: operator permission level checks are used for command permissions.");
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

    public @NotNull MessageContainer messages() {
        return config.messages();
    }

    public @NotNull Path configDir() {
        return configDir;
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

    public @Nullable TreasuryApi treasury() {
        EconomyService current = economy;
        return current == null ? TreasuryBridge.api() : current.treasury();
    }

    public @NotNull PartyNames partyNames() {
        return partyNames;
    }

    public @NotNull SubregionWandService subregionWand() {
        return subregionWand;
    }

    public @NotNull CaptureCooldown captureCooldown() {
        return captureCooldown;
    }

    public @NotNull CaptureRegistry captureRegistry() {
        return captureRegistry;
    }

    public @NotNull MainThreadTickScheduler tickScheduler() {
        return tickScheduler;
    }

    public boolean isCaptureInFlight(@NotNull String regionId, @NotNull UUID worldId) {
        return captureRegistry.isInFlight(regionId, worldId);
    }

    public @NotNull FirmLookup firmLookup() {
        return firmLookup;
    }

    public @NotNull FirmStaff firmStaff() {
        return firmStaff;
    }

    public @NotNull ExecutorState executors() {
        return executors;
    }

    public @NotNull MainThreadExecutor mainThread() {
        return mainThread;
    }

    public @NotNull RealtyEvents events() {
        return events;
    }

    public @NotNull RegionProfileService regionProfiles() {
        return regionProfiles;
    }

    public @NotNull SignService signs() {
        return signs;
    }

    public @NotNull ProfileApplicator profiles() {
        return profiles;
    }

    public @NotNull PlotAccessService plotAccess() {
        return plotAccess;
    }

    public @NotNull FirmClosureService firmClosure() {
        return firmClosure;
    }

    public @NotNull NotificationService notifications() {
        return notifications;
    }

    public @Nullable QueryService queryService() {
        return queryService;
    }

    public @Nullable ActorContexts actors() {
        return actors;
    }

    public @Nullable PartyResolver partyResolver() {
        return partyResolver;
    }

    public @NotNull DefaultParties defaultParties() {
        return defaultParties.get();
    }

    public @NotNull LevyCatalog levyCatalog() {
        return levyCatalog.get();
    }

    public @Nullable MinecraftServer currentServer() {
        return ServerLifecycleHooks.getCurrentServer();
    }

    public @NotNull Logger logger() {
        return logger;
    }

    /** Reloads all config files; also retries backend startup if the initial startup failed. */
    public synchronized String reload() {
        try {
            if (config == null) {
                config = RealtyConfig.load(configDir);
            } else {
                config.reload();
            }
            if (regionProfiles != null) {
                regionProfiles.configure(config.regionProfileSettings());
            }
            boolean startedBackend = false;
            if (backend == null) {
                initializeBackend(configDir);
                startedBackend = true;
            } else if (!config.database().equals(activeDatabase)) {
                switchDatabase(configDir, config.database());
            } else {
                // Rebuild the economy wrapper so holding.enabled changes and a refreshed Treasury API apply.
                TreasuryBridge.reset();
                this.economy = new EconomyService(this.backend, config.holdingEnabled(), events, logger);
                this.actors = new ActorContexts(this::treasury, () -> this.config.settings(), this.backend);
            }
            MinecraftServer server = currentServer();
            if (server != null) {
                attachServer(server);
                sweeper.start(server, config.sweepIntervalTicks());
                reresolveParties();
                compileLevyCatalog(false);
                if (profiles != null) {
                    profiles.applyAll();
                }
            }
            if (queryService != null) {
                queryService.reload();
            }
            return startedBackend ? "Configuration reloaded and backend started." : "Configuration reloaded.";
        } catch (Throwable failure) {
            logger.log(Level.SEVERE, "Realty reload failed", failure);
            return "Reload failed: " + failure.getMessage();
        }
    }

    // --- Lifecycle events ---

    private void onRegisterCommands(RegisterCommandsEvent event) {
        new RealtyCommands(this).register(event.getDispatcher());
    }

    private void onServerTick(ServerTickEvent.Post event) {
        mainThread.drain();
    }

    private void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        attachServer(server);
        if (backend != null) {
            compileLevyCatalog(false);
            reresolveParties();
        }
        if (database != null) {
            RegionOps.syncWorlds(database, server);
        }
        if (config != null) {
            sweeper.start(server, config.sweepIntervalTicks());
        }
        if (profiles != null) {
            profiles.applyAll();
        }
        if (firmClosure != null && plotAccess != null) {
            firmClosure.passOn().thenCompose(ignored -> plotAccess.syncAll())
                    .whenComplete((report, failure) -> {
                        if (failure != null) {
                            logger.log(Level.WARNING, "Initial plot access sync failed; it will be retried", failure);
                        } else if (report != null && !report.problems().isEmpty()) {
                            report.problems().forEach(problem -> logger.warning("Plot access: " + problem));
                        }
                    });
        }
        if (!taxRegistered) {
            taxRegistered = true;
            try {
                new PropertyTaxService(this).register();
            } catch (Throwable failure) {
                logger.log(Level.WARNING, "Could not register the property tax listener", failure);
            }
        }
        if (RegionOps.worldEditAvailable()) {
            try {
                io.github.md5sha256.realty.schematic.Occlusion.learnEveryMaterial();
            } catch (Throwable failure) {
                logger.log(Level.FINE, "Could not pre-learn WorldEdit block materials", failure);
            }
        }
        if (queryService != null) {
            queryService.start();
        }
    }

    private void attachServer(@NotNull MinecraftServer server) {
        mainThread.attach(server);
        attachPartyResolver(server);
        if (listeners == null) {
            listeners = new RealtyListeners(this);
        }
        listeners.attach(server);
    }

    private void attachPartyResolver(@NotNull MinecraftServer server) {
        HoldingAccount holding = economy == null ? HoldingAccount.none("Treasury is not available") : economy.holding();
        this.partyResolver = new PartyResolver(server, treasury(), backend, firmLookup, holding);
    }

    private void onServerStopping(ServerStoppingEvent event) {
        captureRegistry.cancelAll();
        sweeper.stop();
        if (notifications != null) {
            notifications.flushOffline();
        }
        if (queryService != null) {
            queryService.stop();
        }
        if (listeners != null) {
            listeners.detach();
        }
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

    // --- Levies and default parties ---

    /** Compiles fees.yml into the levy catalog; logs what is wrong unless {@code quiet}. */
    private void compileLevyCatalog(boolean quiet) {
        PartyResolver resolver = this.partyResolver;
        if (resolver == null || config == null) {
            return;
        }
        long ticket = levyCompiles.start();
        Runnable compile = () -> {
            ConfiguredLevyCatalog.Compiled compiled;
            try {
                compiled = ConfiguredLevyCatalog.compile(config.feeSettings(), resolver);
            } catch (RuntimeException failure) {
                logger.log(Level.SEVERE, "Failed to compile the levies of fees.yml; the levies in use are kept", failure);
                return;
            }
            boolean newest = levyCompiles.applyIfNewest(ticket, () -> {
                levyCatalog.set(compiled.catalog());
                return compiled;
            }).isPresent();
            if (newest && !quiet) {
                compiled.errors().forEach(logger::severe);
                compiled.warnings().forEach(logger::warning);
                try {
                    for (String name : ConfiguredLevyCatalog.missingChoices(compiled.catalog(),
                            backend.listChosenLevyNames())) {
                        logger.warning("The levy '" + name + "' is chosen for some plots or authorities, but fees.yml"
                                + " no longer defines it. They use their authority's choice or the default levy instead"
                                + " until the choice is changed.");
                    }
                } catch (RuntimeException failure) {
                    logger.log(Level.WARNING, "Could not check the levy choices against fees.yml", failure);
                }
            }
        };
        if (quiet) {
            compile.run();
        } else {
            executors.dbExec().execute(compile);
        }
    }

    private void reresolveParties() {
        Settings current = config.settings();
        PartyResolver resolver = this.partyResolver;
        if (resolver == null) {
            return;
        }
        long ticket = defaultPartyResolutions.start();
        executors.dbExec().execute(() -> {
            DefaultParties resolved;
            try {
                resolved = resolveDefaults(current, resolver);
            } catch (RuntimeException failure) {
                logger.log(Level.SEVERE, "Failed to resolve the default parties", failure);
                resolved = DefaultParties.unresolved();
            }
            DefaultParties finalResolved = resolved;
            defaultPartyResolutions.applyIfNewest(ticket, () -> {
                defaultParties.set(finalResolved);
                return finalResolved;
            }).ifPresent(previous -> {
                finalResolved.errors().forEach(logger::severe);
                finalResolved.warnings().forEach(logger::warning);
            });
        });
    }

    private static DefaultParties resolveDefaults(Settings settings, PartyResolver resolver) {
        List<String> errors = new java.util.ArrayList<>();
        List<String> warnings = new java.util.ArrayList<>();
        Party authority = resolveRequired("default-freehold-authority", settings.defaultFreeholdAuthority(), resolver,
                errors, warnings);
        Party landlord = resolveRequired("default-leasehold-landlord", settings.defaultLeaseholdLandlord(), resolver,
                errors, warnings);
        PartySetting titleSetting = settings.defaultFreeholdTitleholder();
        Party titleholder = titleSetting == null ? null
                : resolveRequired("default-freehold-titleholder", titleSetting, resolver, errors, warnings);
        boolean titleUnresolved = titleSetting != null && titleholder == null;
        return new DefaultParties(authority, landlord, titleholder, titleUnresolved, null,
                List.copyOf(errors), List.copyOf(warnings));
    }

    private static @Nullable Party resolveRequired(String key, @Nullable PartySetting setting, PartyResolver resolver,
                                                   List<String> errors, List<String> warnings) {
        if (setting == null) {
            errors.add(key + " is not set");
            return null;
        }
        return setting.resolve(key, name -> resolver.resolve(name, PartyType.ALL, null), errors, warnings).orElse(null);
    }
}
