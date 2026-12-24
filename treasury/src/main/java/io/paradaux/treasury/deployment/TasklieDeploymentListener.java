package io.paradaux.treasury.deployment;

import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.startup.ReleaseCohort;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * NeoForge port of the Tasklie activation reporter: reports only after the whole
 * server has started, never from the mod constructor alone.
 */
public final class TasklieDeploymentListener {

    private final Logger logger;
    private final String version;
    private final TasklieDeployment deployment;
    private final HiberniaScheduler scheduler;
    private final AtomicBoolean finished = new AtomicBoolean();
    private final AtomicBoolean sending = new AtomicBoolean();
    private volatile boolean started;
    private int attempts;

    private TasklieDeploymentListener(
            Logger logger, String version, TasklieDeployment deployment, HiberniaScheduler scheduler) {
        this.logger = logger;
        this.version = version;
        this.deployment = deployment;
        this.scheduler = scheduler;
    }

    public static void register(HiberniaMod mod, YamlConfig config, HiberniaScheduler scheduler, String version) {
        if (!config.getBoolean("tasklie.enabled", false)) return;
        String token = System.getenv("TASKLIE_DEPLOYMENT_TOKEN");
        if (token == null || token.isBlank()) token = config.getString("tasklie.token", "");
        try {
            var deployment = new TasklieDeployment(
                    HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(5))
                            .followRedirects(HttpClient.Redirect.NEVER)
                            .build(),
                    TasklieDeployment.ENDPOINT,
                    token,
                    config.getString("tasklie.environment", "democracycraft-plugins"),
                    config.getString("tasklie.app", "democracycraft-plugins"),
                    version,
                    Instant.now());
            var listener = new TasklieDeploymentListener(mod.logger(), version, deployment, scheduler);
            NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) -> listener.onServerStarted());
        } catch (IllegalArgumentException failure) {
            // Never print configuration values, tokens, request/response bodies or exception details.
            mod.logger().warning(
                    "Tasklie deployment reporting disabled: check token, environment, app and release version.");
        }
    }

    private void onServerStarted() {
        if (started) return;
        started = true;
        scheduler.runTimer(1L, 1200L, this::tick);
    }

    private void tick() {
        if (finished.get()) return;
        try {
            ReleaseCohort.verify(version, name -> installedVersion(name));
        } catch (IllegalStateException incomplete) {
            finished.set(true);
            logger.warning("Tasklie deployment not reported: economy plugins are disabled or versions differ.");
            return;
        }
        if (!sending.compareAndSet(false, true)) return;
        attempts++;
        scheduler.runAsync(() -> {
            try {
                var result = deployment.send();
                if (result == TasklieDeployment.Result.ACCEPTED) {
                    finished.set(true);
                    logger.info("Tasklie confirmed live economy release " + version);
                } else if (result == TasklieDeployment.Result.REJECTED || attempts >= 10) {
                    finished.set(true);
                    logger.warning(
                            "Tasklie deployment report failed; check deployment credentials and connectivity. No further retries this startup.");
                } else {
                    logger.warning("Tasklie deployment report unavailable; retrying in 60 seconds.");
                }
            } finally {
                sending.set(false);
            }
        });
    }

    private static String installedVersion(String name) {
        String modId = switch (name) {
            case "Treasury" -> "treasury";
            case "Business" -> "business";
            case "TreasuryAPI" -> "treasuryapi";
            // ChestShop is replaced on NeoForge by Elements: Economy.
            case "ChestShop" -> "elements_economy";
            default -> name.toLowerCase(java.util.Locale.ROOT);
        };
        try {
            ModList list = ModList.get();
            if (list == null) return null;
            return list.getModContainerById(modId)
                    .map(c -> c.getModInfo().getVersion().toString())
                    .orElse(null);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }
}
