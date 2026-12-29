package io.paradaux.treasuryapi;

import io.paradaux.treasuryapi.commands.DeveloperAppCommand;
import io.paradaux.treasuryapi.commands.resolvers.GrantRefResolver;
import io.paradaux.treasuryapi.listeners.DeveloperAppSessions;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.minecraft.server.level.ServerPlayer;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.zaxxer.hikari.HikariDataSource;
import io.paradaux.common.ModResources;
import io.paradaux.business.api.BusinessApi;
import io.paradaux.common.JwtKeys;
import io.paradaux.hibernia.framework.commander.CommandManager;
import io.paradaux.hibernia.framework.guice.HiberniaModule;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasuryapi.commands.TreasuryAPICommand;
import io.paradaux.treasuryapi.guice.DatabaseModule;
import io.paradaux.treasuryapi.guice.TreasuryAPIModule;
import io.paradaux.treasuryapi.model.config.ApiConfiguration;
import io.paradaux.treasuryapi.model.config.DatabaseConfiguration;
import io.paradaux.treasuryapi.model.config.KeycloakConfiguration;
import io.paradaux.treasuryapi.model.config.ReconciliationConfiguration;
import io.paradaux.treasuryapi.tasks.DerivedGroupReconciliationTask;
import io.paradaux.treasuryapi.tasks.GroupReconciliationTask;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

import javax.sql.DataSource;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * NeoForge entry point for TreasuryAPI. Replaces the Paper {@code JavaPlugin}
 * lifecycle: builds the framework module, validates the JWT secret, wires the
 * Treasury and Business APIs, registers /treasuryapi and schedules reconciliation.
 */
@Mod(TreasuryAPI.MOD_ID)
public final class TreasuryAPI {

    public static final String MOD_ID = "treasuryapi";
    public static final String VERSION = ModVersion.VALUE;

    private static volatile TreasuryAPI instance;

    private final Logger logger;
    private final HiberniaMod frameworkMod;
    private HiberniaModule hibernia;
    private Injector injector;
    private final ModResources resources = new ModResources();
    private boolean enabled;
    private DeveloperAppSessions sessions;

    public TreasuryAPI(IEventBus modEventBus) {
        instance = this;
        this.logger = Logger.getLogger("TreasuryAPI");
        Path configDir = FMLPaths.CONFIGDIR.get().resolve(MOD_ID);
        try {
            Files.createDirectories(configDir);
        } catch (IOException e) {
            throw new IllegalStateException("Could not create config directory " + configDir, e);
        }
        this.frameworkMod = new HiberniaMod(MOD_ID, VERSION, configDir, logger);
        try {
            enable();
            NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> shutdown(null));
        } catch (RuntimeException | Error failure) {
            shutdown(failure);
            logger.log(Level.SEVERE, "TreasuryAPI startup failed.", failure);
            throw failure;
        }
    }

    public static TreasuryAPI getInstance() {
        return instance;
    }

    public static <T> T service(Class<T> type) {
        TreasuryAPI current = instance;
        if (current == null || !current.enabled || current.injector == null) {
            throw new IllegalStateException("TreasuryAPI is not enabled");
        }
        return current.injector.getInstance(type);
    }

    public Logger logger() {
        return logger;
    }

    public String version() {
        return VERSION;
    }

    private void enable() {
        logger.info("Loading configuration...");
        hibernia = HiberniaModule.forMod(frameworkMod)
                .configurationComponents(
                        DatabaseConfiguration.class,
                        ApiConfiguration.class,
                        KeycloakConfiguration.class,
                        ReconciliationConfiguration.class)
                .handlers(TreasuryAPICommand.class, DeveloperAppCommand.class)
                .resolvers(GrantRefResolver.class)
                .permissions(TreasuryApiPermissions.create(id -> sessions != null && sessions.visible(id)))
                .build();

        DatabaseConfiguration dbCfg = hibernia.configuration(DatabaseConfiguration.class);
        if (dbCfg == null) {
            throw new IllegalStateException("DatabaseConfiguration not found.");
        }
        ApiConfiguration apiCfg = hibernia.configuration(ApiConfiguration.class);
        String jwtSecret = apiCfg != null ? apiCfg.jwtSecret() : null;
        if (jwtSecret == null
                || jwtSecret.isBlank()
                || jwtSecret.equals("change-me-please-use-a-long-random-secret-key")
                || jwtSecret.length() < 32) {
            throw new IllegalStateException(
                    "api.jwt-secret is unset, the placeholder default, or shorter than 32 characters. "
                            + "Set a long random secret matching the Treasury REST API before enabling.");
        }
        try {
            JwtKeys.deriveHmacKey(jwtSecret);
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                    "api.jwt-secret could not derive a valid signing key: " + e.getMessage()
                            + " (a base64: secret must decode to at least 32 bytes).",
                    e);
        }

        TreasuryApi treasuryApi = resolveTreasuryApi();
        BusinessApi businessApi = resolveBusinessApi();
        FeatureFlagApi featureFlags = resolveFeatureFlags();

        logger.info("Setting up dependency injection...");
        this.injector = Guice.createInjector(
                hibernia, new TreasuryAPIModule(this, treasuryApi, businessApi, featureFlags), new DatabaseModule(dbCfg));
        DataSource dataSource = injector.getInstance(DataSource.class);
        if (dataSource instanceof HikariDataSource pool) resources.onStop(pool::close);
        resources.onStop(injector.getInstance(HiberniaScheduler.class)::shutdown);

        sessions = injector.getInstance(DeveloperAppSessions.class);
        injector.getInstance(CommandManager.class).registerAll();
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (enabled && event.getEntity() instanceof ServerPlayer player) sessions.join(player);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (enabled && event.getEntity() instanceof ServerPlayer player) sessions.quit(player.getUUID());
        });
        sessions.schedule();

        ReconciliationConfiguration reconCfg = hibernia.configuration(ReconciliationConfiguration.class);
        if (reconCfg != null && reconCfg.isEnabled()) {
            HiberniaScheduler scheduler = injector.getInstance(HiberniaScheduler.class);
            injector.getInstance(DerivedGroupReconciliationTask.class).schedule(scheduler, reconCfg.getIntervalSeconds());
            logger.info("Business/Realty group reconciliation scheduled.");
            if (ModList.get().isLoaded("luckperms")) {
                try {
                    injector.getInstance(GroupReconciliationTask.class)
                            .schedule(scheduler, reconCfg.getIntervalSeconds());
                    logger.info("Group reconciliation cron scheduled (every "
                            + Math.max(1L, Math.min(reconCfg.getIntervalSeconds(), 1800L)) + "s).");
                } catch (RuntimeException | LinkageError e) {
                    logger.log(Level.WARNING,
                            "LuckPerms is installed but unavailable — LP reconciliation skipped.", e);
                }
            } else {
                logger.warning("reconciliation.enabled=true but LuckPerms is not installed — LP reconciliation skipped.");
            }
        }

        enabled = true;
        logger.info("TreasuryAPI enabled (NeoForge port " + VERSION + ").");
    }

    private static TreasuryApi resolveTreasuryApi() {
        try {
            Class<?> treasury = Class.forName("io.paradaux.treasury.Treasury");
            return (TreasuryApi) treasury.getMethod("api").invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Treasury mod not found; TreasuryAPI requires Treasury.", e);
        }
    }

    private static BusinessApi resolveBusinessApi() {
        try {
            Class<?> business = Class.forName("io.paradaux.business.Business");
            return (BusinessApi) business.getMethod("api").invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Business mod not found; TreasuryAPI requires Business.", e);
        }
    }

    private static FeatureFlagApi resolveFeatureFlags() {
        try {
            Class<?> treasury = Class.forName("io.paradaux.treasury.Treasury");
            return (FeatureFlagApi) treasury.getMethod("featureFlagApi").invoke(null);
        } catch (ReflectiveOperationException e) {
            return FeatureFlagApi.DISABLED;
        }
    }

    private void shutdown(Throwable startupFailure) {
        enabled = false;
        resources.drain(logger, startupFailure);
        injector = null;
        if (startupFailure == null) logger.info("TreasuryAPI disabled.");
    }
}
