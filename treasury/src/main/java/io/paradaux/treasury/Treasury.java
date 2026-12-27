package io.paradaux.treasury;

import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Module;
import com.zaxxer.hikari.HikariDataSource;
import io.paradaux.common.DataSourceProvider;
import io.paradaux.common.flags.FeatureFlagRuntime;
import io.paradaux.hibernia.framework.commander.CommandManager;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.events.ListenerManager;
import io.paradaux.hibernia.framework.guice.HiberniaModule;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.commands.*;
import io.paradaux.treasury.commands.resolvers.PayTargetResolver;
import io.paradaux.treasury.elements.ElementsBridge;
import io.paradaux.treasury.elements.ShopToggleService;
import io.paradaux.treasury.events.FirstPlayerJoinEvent;
import io.paradaux.treasury.events.OnlinePlayerRosterListener;
import io.paradaux.treasury.events.PlayerLoginListener;
import io.paradaux.treasury.guice.DatabaseModule;
import io.paradaux.treasury.guice.TreasuryModule;
import io.paradaux.treasury.internal.api.TaxApiImpl;
import io.paradaux.treasury.internal.api.TreasuryApiImpl;
import io.paradaux.treasury.internal.model.config.CoreConfigValidation;
import io.paradaux.treasury.internal.model.config.DatabaseConfiguration;
import io.paradaux.treasury.internal.model.config.ExternalAnnouncementConfiguration;
import io.paradaux.treasury.internal.model.config.GovernmentConfiguration;
import io.paradaux.treasury.internal.model.config.LoggingConfiguration;
import io.paradaux.treasury.internal.model.config.SalaryConfiguration;
import io.paradaux.treasury.internal.model.config.TaxCycleConfiguration;
import io.paradaux.treasury.internal.utils.LoggingConfigurer;
import io.paradaux.treasury.internal.utils.TreasuryPermissions;
import io.paradaux.treasury.services.AccountResolutionAuditService;
import io.paradaux.treasury.services.GroupResolver;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.services.SalaryService;
import io.paradaux.treasury.services.TaxCycleRegistry;
import io.paradaux.treasury.services.TaxWebhookService;
import io.paradaux.treasury.services.cache.AccountRedirectCache;
import io.paradaux.treasury.services.impl.GroupResolvers;
import io.paradaux.treasury.startup.SchemaMigrator;
import io.paradaux.treasury.services.impl.ExternalAnnouncementService;
import io.paradaux.treasury.tasks.AccountRedirectRefreshTask;
import io.paradaux.treasury.tasks.AccountResolutionAuditTask;
import io.paradaux.treasury.tasks.ExternalAnnouncementTask;
import io.paradaux.treasury.tasks.SalaryTask;
import io.paradaux.treasury.tasks.TaxCycleTask;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * NeoForge entry point for Treasury. Replaces the Paper {@code JavaPlugin}
 * lifecycle: the mod constructor builds the framework module, migrates the
 * schema, creates the Guice injector, exposes the APIs and hooks commands /
 * listeners onto the NeoForge event bus.
 */
@Slf4j
@Mod(Treasury.MOD_ID)
public class Treasury {

    public static final String MOD_ID = "treasury";
    public static final String VERSION = ModVersion.VALUE;

    private static final Set<String> DEFAULT_PERMISSIONS = Set.of(
            "treasury.command.wrapped",
            "treasury.command",
            "treasury.pay",
            "treasury.balance",
            "treasury.sales",
            "treasury.baltop",
            "treasury.economy",
            "treasury.transactions",
            "treasury.transactions.export",
            "ChestShop.find");

    private static volatile Treasury instance;
    private static volatile io.paradaux.treasury.api.BusinessAccountLookup businessAccountLookup;

    private final Logger logger;
    private final HiberniaMod frameworkMod;
    private HiberniaModule hiberniaModule;
    @Getter
    private Injector injector;
    private DataSource dataSource;
    private ElementsBridge elementsBridge;
    private FeatureFlagRuntime featureFlags;
    private io.paradaux.treasury.services.cache.BalanceDisplayCache displayBalances;
    private io.paradaux.treasury.integration.TreasuryPlaceholders placeholders;
    private boolean enabled;

    public Treasury(IEventBus modEventBus) {
        instance = this;
        this.logger = Logger.getLogger("Treasury");
        Path configDir = FMLPaths.CONFIGDIR.get().resolve(MOD_ID);
        try {
            Files.createDirectories(configDir);
        } catch (IOException e) {
            throw new IllegalStateException("Could not create config directory " + configDir, e);
        }
        this.frameworkMod = new HiberniaMod(MOD_ID, VERSION, configDir, logger);
        io.paradaux.treasury.integration.WorldGuardHook.registerFlag();

        try {
            enableEconomy();
        } catch (RuntimeException | LinkageError failure) {
            logger.log(Level.SEVERE,
                    "Economy startup failed; resolve the release/schema failure before restarting.", failure);
            throw failure;
        }

        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> shutdown());
    }

    public static Treasury getInstance() {
        return instance;
    }

    /** Returns the live TreasuryApi for in-process mod integration (Realty, Business, …). */
    public static TreasuryApi api() {
        return requireInstance().injector.getInstance(TreasuryApi.class);
    }

    public static TaxApi taxApi() {
        return requireInstance().injector.getInstance(TaxApi.class);
    }

    public static <T> T service(Class<T> type) {
        return requireInstance().injector.getInstance(type);
    }

    /** Demand-driven, eventually consistent balances for displays/placeholders. */
    public static io.paradaux.treasury.api.BalanceDisplayApi balanceDisplayApi() {
        return requireInstance().displayBalances;
    }

    /** Platform-neutral placeholder resolver (balance, balance_commas). */
    public static io.paradaux.treasury.integration.TreasuryPlaceholders placeholders() {
        return requireInstance().placeholders;
    }

    /** Live release-flag view; missing/disabled flags fail closed. */
    public static io.paradaux.treasury.api.FeatureFlagApi featureFlagApi() {
        return key -> {
            Treasury current = instance;
            return current != null && current.enabled && current.featureFlags != null
                    && current.featureFlags.isEnabled(key);
        };
    }

    /**
     * Registers the optional Business mod's firm-name lookup. Business calls this on
     * enable so bare firm names in Treasury commands route to the firm's default
     * account instead of the legacy display-name convention.
     */
    public static void setBusinessAccountLookup(io.paradaux.treasury.api.BusinessAccountLookup lookup) {
        businessAccountLookup = lookup;
    }

    public static io.paradaux.treasury.api.BusinessAccountLookup businessAccountLookup() {
        return businessAccountLookup;
    }

    private static Treasury requireInstance() {
        Treasury current = instance;
        if (current == null || !current.enabled) {
            throw new IllegalStateException("Treasury is not enabled");
        }
        return current;
    }

    public Logger logger() {
        return logger;
    }

    public String version() {
        return VERSION;
    }

    /** Current config snapshot; the config POJOs read reloadable values through this. */
    public YamlConfig getConfig() {
        return hiberniaModule.configurationLoader().config();
    }

    private void enableEconomy() {
        io.paradaux.treasury.startup.ReleaseCohort.verifyNeoForge(VERSION,
                id -> net.neoforged.fml.ModList.get().getModContainerById(id)
                        .map(mod -> mod.getModInfo().getVersion().toString()).orElse(null));
        GroupResolver groupResolver = GroupResolvers.create(logger);
        hiberniaModule = HiberniaModule.forMod(frameworkMod)
                .configurationComponents(
                        io.paradaux.treasury.internal.model.config.DatabaseConfiguration.class,
                        io.paradaux.treasury.internal.model.config.EconomyConfiguration.class,
                        ExternalAnnouncementConfiguration.class,
                        io.paradaux.treasury.internal.model.config.GovernmentConfiguration.class,
                        io.paradaux.treasury.internal.model.config.LoggingConfiguration.class,
                        io.paradaux.treasury.internal.model.config.BytebinConfiguration.class,
                        io.paradaux.treasury.internal.model.config.DiscordWebhookConfiguration.class,
                        io.paradaux.treasury.internal.model.config.FineWebhookConfiguration.class,
                        io.paradaux.treasury.internal.model.config.TaxCycleConfiguration.class,
                        io.paradaux.treasury.internal.model.config.CommandLimitsConfiguration.class,
                        io.paradaux.treasury.internal.model.config.ElementsConfiguration.class)
                .handlers(
                        TreasuryCommand.class,
                        WrappedCommand.class,
                        PayCommand.class,
                        PayAccountCommand.class,
                        BalanceCommand.class,
                        BaltopCommand.class,
                        EconomyCommand.class,
                        TransactionsCommand.class,
                        EcoCommand.class,
                        GovCommand.class,
                        FineCommand.class,
                        TaxCommand.class,
                        SalesCommand.class,
                        FindCommand.class,
                        ChestShopToggleCommand.class,
                        ChestShopServerAccountCommand.class)
                .resolvers(PayTargetResolver.class, io.paradaux.treasury.commands.resolvers.PlayerNameResolver.class)
                .listeners(FirstPlayerJoinEvent.class, PlayerLoginListener.class, OnlinePlayerRosterListener.class, io.paradaux.treasury.events.WrappedReminderListener.class)
                .permissions(TreasuryPermissions.create(DEFAULT_PERMISSIONS, groupResolver))
                .build();

        for (String problem : io.paradaux.treasury.internal.model.config.CoreConfigValidation.problems(hiberniaModule.configurationLoader().config())) {
            logger.severe("Invalid config.yml: " + problem);
        }
        LoggingConfiguration logCfg = hiberniaModule.configuration(LoggingConfiguration.class);
        if (logCfg != null) {
            LoggingConfigurer.apply(logCfg.getLevel());
        }

        log.info("Loading Treasury...");

        DatabaseConfiguration dbCfg = hiberniaModule.configuration(DatabaseConfiguration.class);
        String dbPass = dbCfg.getPassword();
        if ("password".equals(dbPass) || "CHANGE_ME".equals(dbPass)) {
            throw new IllegalStateException(
                    "Refusing to start: the database password is still the placeholder default. "
                            + "Set database.password in config.yml.");
        }

        var migration = SchemaMigrator.configure(dbCfg).load().migrate();
        logger.info("Economy schema ready: " + migration.migrationsExecuted + " migration(s) applied.");

        dataSource = DataSourceProvider.builder(
                        dbCfg.getHost(),
                        Integer.parseInt(dbCfg.getPort()),
                        dbCfg.getDatabase(),
                        dbCfg.getUsername(),
                        dbCfg.getPassword())
                .poolName("Treasury-Hikari")
                .maximumPoolSize(Integer.parseInt(dbCfg.getPoolMaximumSize()))
                .minimumIdle(Integer.parseInt(dbCfg.getPoolMinimumIdle()))
                .connectionTimeoutMs(Long.parseLong(dbCfg.getPoolConnectionTimeoutMs()))
                .maxLifetimeMs(Long.parseLong(dbCfg.getPoolMaxLifetimeMs()))
                .keepaliveMs(Long.parseLong(dbCfg.getPoolKeepaliveMs()))
                .leakDetectionThresholdMs(30_000L)
                .statementCaching(true)
                .build()
                .get();

        List<Module> modules = new ArrayList<>();
        modules.add(hiberniaModule);
        modules.add(new TreasuryModule(this, groupResolver));
        modules.add(new DatabaseModule(dataSource));
        this.injector = Guice.createInjector(modules);

        GovernmentConfiguration govCfg = injector.getInstance(GovernmentConfiguration.class);
        logger.info("Government accounts: starting-balances='" + govCfg.getStartingBalancesAccount()
                + "', tax-income='" + govCfg.getTaxIncomeAccount()
                + "', fines='" + govCfg.getFinesAccount() + "'");
        injector.getInstance(LedgerService.class).bootstrapGovernmentAccounts();

        try {
            injector.getInstance(io.paradaux.treasury.services.ConfigPublishService.class).publish();
        } catch (RuntimeException e) {
            logger.warning("Could not publish config to economy_config: " + e);
        }
        featureFlags = new FeatureFlagRuntime(dataSource, message -> logger.warning(message));
        featureFlags.start();

        // Commands register on the NeoForge RegisterCommandsEvent; listeners register on the game bus.
        injector.getInstance(CommandManager.class).registerAll();
        injector.getInstance(ListenerManager.class).registerAll();

        // Keep the API eager so a bad API wiring surfaces at startup, not on first use.
        injector.getInstance(TreasuryApiImpl.class);
        injector.getInstance(TaxApiImpl.class);
        elementsBridge = injector.getInstance(ElementsBridge.class);
        injector.getInstance(ShopToggleService.class);

        displayBalances = new io.paradaux.treasury.services.cache.BalanceDisplayCache(
                injector.getInstance(io.paradaux.treasury.services.AccountService.class)::getDisplayBalances, logger);
        placeholders = new io.paradaux.treasury.integration.TreasuryPlaceholders(displayBalances);
        injector.getInstance(HiberniaScheduler.class).runTimer(20L, 20L, displayBalances);

        enabled = true;
        scheduleTaxCycles();
        scheduleSalaries();
        scheduleAccountResolutionAudit();
        scheduleAccountRedirectRefresh();
        new ExternalAnnouncementTask(injector.getInstance(ExternalAnnouncementService.class))
                .schedule(injector.getInstance(HiberniaScheduler.class),
                        injector.getInstance(ExternalAnnouncementConfiguration.class).getIntervalSeconds());
        io.paradaux.treasury.deployment.TasklieDeploymentListener.register(
                frameworkMod, getConfig(), injector.getInstance(HiberniaScheduler.class), VERSION);
        logger.info("Treasury enabled (NeoForge port " + VERSION + ").");
    }

    private void scheduleSalaries() {
        SalaryConfiguration salaryCfg = injector.getInstance(SalaryConfiguration.class);
        if (!salaryCfg.isEnabled()) {
            return;
        }
        SalaryService salaryService = injector.getInstance(SalaryService.class);
        new SalaryTask(injector.getInstance(HiberniaScheduler.class), salaryService)
                .schedule(salaryCfg.getIntervalSeconds());
        logger.info("Government salaries enabled (every " + salaryCfg.getIntervalSeconds() + "s, "
                + salaryCfg.getAmounts().size() + " group(s), from " + salaryCfg.getGovernmentAccount() + ")");
    }

    private void scheduleAccountResolutionAudit() {
        new AccountResolutionAuditTask(injector.getInstance(AccountResolutionAuditService.class))
                .schedule(injector.getInstance(HiberniaScheduler.class));
    }

    private void scheduleAccountRedirectRefresh() {
        new AccountRedirectRefreshTask(injector.getInstance(AccountRedirectCache.class))
                .schedule(injector.getInstance(HiberniaScheduler.class));
    }

    private void scheduleTaxCycles() {
        TaxCycleConfiguration cycleCfg = injector.getInstance(TaxCycleConfiguration.class);
        TaxApi taxApi = injector.getInstance(TaxApi.class);
        TaxCycleRegistry registry = injector.getInstance(TaxCycleRegistry.class);
        TaxWebhookService webhook = injector.getInstance(TaxWebhookService.class);
        HiberniaScheduler scheduler = injector.getInstance(HiberniaScheduler.class);

        if (cycleCfg.isDailyEnabled()) {
            TaxCycleTask.daily(scheduler, taxApi, registry, webhook, cycleCfg.getDailyHour())
                    .scheduleNext();
            logger.info("Daily tax cycle enabled (hour=" + cycleCfg.getDailyHour() + ")");
        }
        if (cycleCfg.isWeeklyEnabled()) {
            TaxCycleTask.weekly(
                            scheduler,
                            taxApi,
                            registry,
                            webhook,
                            cycleCfg.getWeeklyHour(),
                            cycleCfg.getWeeklyDayOfWeek())
                    .scheduleNext();
            logger.info("Weekly tax cycle enabled (day=" + cycleCfg.getWeeklyDayOfWeek()
                    + ", hour=" + cycleCfg.getWeeklyHour() + ")");
        }
        if (cycleCfg.isMonthlyEnabled()) {
            TaxCycleTask.monthly(
                            scheduler,
                            taxApi,
                            registry,
                            webhook,
                            cycleCfg.getMonthlyHour(),
                            cycleCfg.getMonthlyDayOfMonth())
                    .scheduleNext();
            logger.info("Monthly tax cycle enabled (day-of-month=" + cycleCfg.getMonthlyDayOfMonth()
                    + ", hour=" + cycleCfg.getMonthlyHour() + ")");
        }
    }

    private void shutdown() {
        if (!enabled && injector == null) {
            return;
        }
        enabled = false;
        if (elementsBridge != null) elementsBridge.close();
        try {
            if (injector != null) {
                injector.getInstance(HiberniaScheduler.class).shutdown();
            }
        } catch (RuntimeException ignored) {
            // best-effort shutdown
        }
        if (featureFlags != null) {
            featureFlags.close();
            featureFlags = null;
        }
        if (displayBalances != null) {
            displayBalances.close();
            displayBalances = null;
        }
        if (dataSource instanceof HikariDataSource hds) {
            hds.close();
        }
        dataSource = null;
        injector = null;
        logger.info("Treasury disabled.");
    }
}
