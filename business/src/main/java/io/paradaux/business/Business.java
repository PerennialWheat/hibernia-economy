package io.paradaux.business;

import com.google.inject.Guice;
import com.google.inject.Injector;
import com.zaxxer.hikari.HikariDataSource;
import io.paradaux.business.api.BusinessApi;
import io.paradaux.business.integration.BusinessPlaceholders;
import io.paradaux.business.commands.*;
import io.paradaux.business.commands.resolvers.FirmNameResolver;
import io.paradaux.business.commands.resolvers.FirmPlayerResolver;
import io.paradaux.business.commands.resolvers.OnlineFirmNameResolver;
import io.paradaux.business.commands.resolvers.RolePermissionResolver;
import io.paradaux.business.guice.BusinessModule;
import io.paradaux.business.guice.DatabaseModule;
import io.paradaux.business.internal.model.config.DatabaseConfiguration;
import io.paradaux.business.internal.model.config.FirmConfiguration;
import io.paradaux.business.jobs.DirectDebitJob;
import io.paradaux.business.jobs.ExpireRequestsJob;
import io.paradaux.business.jobs.ReconcileAccountMembersJob;
import io.paradaux.business.listeners.ChestShopSaleListener;
import io.paradaux.business.listeners.DebitReminders;
import io.paradaux.business.listeners.FirmBalanceTaxListener;
import io.paradaux.business.listeners.OnlineRosterListener;
import io.paradaux.business.platform.BusinessPermissions;
import io.paradaux.business.services.FirmSalesNotificationService;
import io.paradaux.hibernia.framework.commander.CommandManager;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.events.ListenerManager;
import io.paradaux.hibernia.framework.guice.HiberniaModule;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.api.SalesQueryApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.tax.TaxCycleType;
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
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * NeoForge entry point for Business. Replaces the Paper {@code JavaPlugin}
 * lifecycle: the mod constructor builds the framework module, creates the Guice
 * injector, exposes the public API and hooks commands/listeners onto the NeoForge
 * event bus.
 */
@Slf4j
@Mod(Business.MOD_ID)
public class Business {

    public static final String MOD_ID = "business";
    public static final String VERSION = ModVersion.VALUE;

    private static volatile Business instance;
    private BusinessPlaceholders placeholders;

    public static BusinessPlaceholders placeholders() {
        Business current = instance;
        if (current == null || !current.enabled) throw new IllegalStateException("Business is not enabled");
        return current.placeholders;
    }

    private final Logger logger;
    private final HiberniaMod frameworkMod;
    private HiberniaModule hiberniaModule;
    private Injector injector;
    private DataSource dataSource;
    private volatile boolean enabled;

    public Business(IEventBus modEventBus) {
        instance = this;
        this.logger = Logger.getLogger("Business");
        Path configDir = FMLPaths.CONFIGDIR.get().resolve(MOD_ID);
        try {
            Files.createDirectories(configDir);
        } catch (IOException e) {
            throw new IllegalStateException("Could not create config directory " + configDir, e);
        }
        this.frameworkMod = new HiberniaMod(MOD_ID, VERSION, configDir, logger);
        try {
            enable();
        } catch (RuntimeException | LinkageError failure) {
            logger.log(Level.SEVERE, "Business startup failed.", failure);
            throw failure;
        }
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> shutdown());
    }

    public static Business getInstance() {
        return instance;
    }

    /** Returns the live BusinessApi for in-process mod integration (TreasuryAPI, Realty, ...). */
    public static BusinessApi api() {
        Business current = instance;
        if (current == null || !current.enabled || current.injector == null) {
            throw new IllegalStateException("Business is not enabled");
        }
        return current.injector.getInstance(BusinessApi.class);
    }

    public static <T> T service(Class<T> type) {
        Business current = instance;
        if (current == null || !current.enabled || current.injector == null) {
            throw new IllegalStateException("Business is not enabled");
        }
        return current.injector.getInstance(type);
    }

    public Logger logger() {
        return logger;
    }

    public String version() {
        return VERSION;
    }

    public YamlConfig getConfig() {
        return hiberniaModule.configurationLoader().config();
    }

    /** Re-read config.yml and re-process every @ConfigurationComponent in place. */
    public void reloadConfig() {
        hiberniaModule.configurationLoader().reload();
    }

    private static TreasuryApi treasuryApi() {
        try {
            Class<?> treasury = Class.forName("io.paradaux.treasury.Treasury");
            return (TreasuryApi) treasury.getMethod("api").invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Treasury mod not found; Business requires Treasury.", e);
        }
    }

    private static SalesQueryApi salesQueryApi() {
        try {
            Class<?> treasury = Class.forName("io.paradaux.treasury.Treasury");
            return (SalesQueryApi) treasury.getMethod("service", Class.class).invoke(null, SalesQueryApi.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Treasury SalesQueryApi not found; Business requires Treasury.", e);
        }
    }

    private static FeatureFlagApi featureFlagApi() {
        try {
            Class<?> treasury = Class.forName("io.paradaux.treasury.Treasury");
            return (FeatureFlagApi) treasury.getMethod("featureFlagApi").invoke(null);
        } catch (ReflectiveOperationException e) {
            return FeatureFlagApi.DISABLED;
        }
    }

    private void enable() {
        hiberniaModule = HiberniaModule.forMod(frameworkMod)
                .configurationComponents(DatabaseConfiguration.class)
                .handlers(
                        AccountCommands.class,
                        MenuCommands.class,
                        FirmCommands.class,
                        HelpCommands.class,
                        MiscCommands.class,
                        RequestCommands.class,
                        RoleCommands.class,
                        StaffCommands.class,
                        ReloadCommand.class,
                        TaxCommands.class,
                        SalesCommands.class,
                        ChatCommands.class,
                        DirectDebitCommands.class,
                        io.paradaux.business.commands.WrappedCommands.class)
                .resolvers(
                        FirmPlayerResolver.class,
                        io.paradaux.business.commands.resolvers.ExactFirmPlayerResolver.class,
                        FirmNameResolver.class,
                        OnlineFirmNameResolver.class,
                        RolePermissionResolver.class)
                .listeners(
                        FirmBalanceTaxListener.class,
                        ChestShopSaleListener.class,
                        OnlineRosterListener.class,
                        DebitReminders.class, io.paradaux.business.listeners.DisplacedFirmNotices.class,
                        io.paradaux.business.listeners.WrappedReminders.class)
                .permissions(BusinessPermissions.create())
                .build();

        DatabaseConfiguration dbCfg = hiberniaModule.configuration(DatabaseConfiguration.class);
        if (dbCfg == null) {
            throw new IllegalStateException("DatabaseConfiguration not found.");
        }
        String dbPass = dbCfg.getPassword();
        if ("password".equals(dbPass) || "CHANGE_ME".equals(dbPass)) {
            throw new IllegalStateException(
                    "Refusing to start: the database password is still the placeholder default. "
                            + "Set database.password in config.yml.");
        }

        logger.info("Loading Business...");
        TreasuryApi treasury = treasuryApi();
        SalesQueryApi sales = salesQueryApi();
        FeatureFlagApi flags = featureFlagApi();
        this.injector = Guice.createInjector(
                hiberniaModule, new BusinessModule(this, treasury, sales, flags), new DatabaseModule(dbCfg));
        this.dataSource = injector.getInstance(DataSource.class);

        injector.getInstance(CommandManager.class).registerAll();
        injector.getInstance(ListenerManager.class).registerAll();
        treasury.getTaxApi().registerCycleParticipant("Business", TaxCycleType.WEEKLY);

        HiberniaScheduler scheduler = injector.getInstance(HiberniaScheduler.class);
        injector.getInstance(ExpireRequestsJob.class).schedule();
        injector.getInstance(io.paradaux.business.jobs.DisplacedFirmSweepJob.class).schedule();
        injector.getInstance(ReconcileAccountMembersJob.class).schedule();
        injector.getInstance(DirectDebitJob.class).schedule();
        injector.getInstance(DebitReminders.class).schedule();

        BusinessApi api = injector.getInstance(BusinessApi.class);
        placeholders = new BusinessPlaceholders(api, scheduler::runAsync, () -> {
            var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            return server == null || server.isSameThread();
        }, logger);
        try {
            Class<?> treasuryClass = Class.forName("io.paradaux.treasury.Treasury");
            treasuryClass
                    .getMethod("setBusinessAccountLookup", io.paradaux.treasury.api.BusinessAccountLookup.class)
                    .invoke(null, (io.paradaux.treasury.api.BusinessAccountLookup) name -> {
                        var firm = api.firms().getFirmByName(name);
                        return firm == null || Boolean.TRUE.equals(firm.getArchived())
                                ? null
                                : firm.getDefaultAccountId();
                    });
        } catch (ReflectiveOperationException e) {
            logger.warning("Could not register BusinessAccountLookup with Treasury: " + e);
        }

        FirmSalesNotificationService salesNotifications =
                injector.getInstance(FirmSalesNotificationService.class);
        long flushTicks = injector.getInstance(FirmConfiguration.class).getSalesNotifyFlushSeconds() * 20L;
        scheduler.runTimer(flushTicks, flushTicks, salesNotifications::flush);

        try {
            injector.getInstance(io.paradaux.business.chat.FirmChatService.class).initialise();
        } catch (Throwable t) {
            logger.info("Firm chat unavailable: " + t.getClass().getSimpleName());
        }

        enabled = true;
        logger.info("Business enabled (NeoForge port " + VERSION + ").");
    }

    private void shutdown() {
        if (!enabled && injector == null) {
            return;
        }
        enabled = false;
        try {
            if (injector != null) {
                try {
                    injector.getInstance(io.paradaux.business.chat.FirmChatService.class).shutdown();
                } catch (RuntimeException ignored) {
                }
                injector.getInstance(HiberniaScheduler.class).shutdown();
            }
        } catch (RuntimeException ignored) {
        }
        if (dataSource instanceof HikariDataSource hds) {
            hds.close();
        }
        dataSource = null;
        injector = null;
        logger.info("Business disabled.");
    }
}
