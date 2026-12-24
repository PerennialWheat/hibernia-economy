package io.paradaux.business.internal.model.config;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.configurator.ConfigurationLoader;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.platform.HiberniaMod;

import java.util.List;
import java.util.logging.Logger;

/**
 * General firm settings.
 *
 * <p>Config location: {@code config.yml} under the {@code firm:} key.
 */
@Singleton
public class FirmConfiguration {

    private static final int DEFAULT_OWNED_FIRM_LIMIT = 3;
    private static final int DEFAULT_CREATE_COOLDOWN_SECONDS = 300;
    private static final int DEFAULT_MAX_SALES_EXPORT_DAYS = 30;
    private static final int DEFAULT_SALES_NOTIFY_FLUSH_SECONDS = 15;

    private final ConfigurationLoader configLoader;
    private final Logger logger;

    private int ownedFirmLimit;
    private int createCooldownSeconds;
    private String salesExplorerUrl;
    private int maxSalesExportDays;
    private boolean salesNotifyDefault;
    private int salesNotifyFlushSeconds;
    private List<String> blockedNameTerms;

    @Inject
    public FirmConfiguration(ConfigurationLoader configLoader, HiberniaMod mod) {
        this.configLoader = configLoader;
        this.logger = mod.logger();
        load();
    }

    /** Re-reads the values from the already-reloaded {@code config.yml}. */
    public void reload() {
        load();
    }

    private void load() {
        YamlConfig cfg = configLoader.config();
        this.blockedNameTerms = List.copyOf(cfg.getStringList("firm.name-filter.blocked-terms"));
        this.ownedFirmLimit = cfg.getInt("firm.owned-limit", DEFAULT_OWNED_FIRM_LIMIT);
        logger.info(
                ownedFirmLimit > 0
                        ? "Firm ownership limit: " + ownedFirmLimit + " per player"
                        : "Firm ownership limit: unlimited");
        this.createCooldownSeconds = cfg.getInt("firm.create-cooldown-seconds", DEFAULT_CREATE_COOLDOWN_SECONDS);
        logger.info(
                createCooldownSeconds > 0
                        ? "Firm creation cooldown: " + createCooldownSeconds + "s per player"
                        : "Firm creation cooldown: disabled");
        this.salesExplorerUrl = cfg.getString("sales.explorer-url", "");
        this.maxSalesExportDays = cfg.getInt("sales.max-export-days", DEFAULT_MAX_SALES_EXPORT_DAYS);
        this.salesNotifyDefault = cfg.getBoolean("sales.notify-default", false);
        this.salesNotifyFlushSeconds = Math.max(
                1, cfg.getInt("sales.notify-flush-seconds", DEFAULT_SALES_NOTIFY_FLUSH_SECONDS));
    }

    public int getOwnedFirmLimit() {
        return ownedFirmLimit;
    }

    public List<String> getBlockedNameTerms() {
        return blockedNameTerms;
    }

    public boolean hasOwnedFirmLimit() {
        return ownedFirmLimit > 0;
    }

    public int getCreateCooldownSeconds() {
        return createCooldownSeconds;
    }

    public boolean hasCreateCooldown() {
        return createCooldownSeconds > 0;
    }

    public String getSalesExplorerUrl() {
        return salesExplorerUrl;
    }

    public boolean hasSalesExplorerUrl() {
        return salesExplorerUrl != null && !salesExplorerUrl.isBlank();
    }

    public int getMaxSalesExportDays() {
        return maxSalesExportDays;
    }

    public boolean isSalesNotifyDefault() {
        return salesNotifyDefault;
    }

    public int getSalesNotifyFlushSeconds() {
        return salesNotifyFlushSeconds;
    }
}
