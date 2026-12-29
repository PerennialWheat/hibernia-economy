package io.paradaux.business.internal.model.config;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.common.BalanceTaxBrackets;
import io.paradaux.hibernia.framework.configurator.ConfigurationLoader;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Configuration for the corporate balance tax feature (config.yml {@code tax.balance:}).
 */
@Singleton
public class BalanceTaxConfiguration {

    private final ConfigurationLoader configLoader;
    private final Logger log;

    private boolean enabled;
    private String governmentAccount;
    private volatile BalanceTaxBrackets brackets = BalanceTaxBrackets.fromRawEntries(Map.of(), message -> {});

    @Inject
    public BalanceTaxConfiguration(ConfigurationLoader configLoader, HiberniaMod mod) {
        this.configLoader = configLoader;
        this.log = mod.logger();
        load();
    }

    /** Re-reads the values from the already-reloaded {@code config.yml}. */
    public void reload() {
        load();
    }

    private void load() {
        YamlConfig cfg = configLoader.config();
        this.enabled = cfg.getBoolean("tax.balance.enabled", false);
        String gov = cfg.getString("tax.balance.government-account", "DCGovernment");
        this.governmentAccount = (gov == null || gov.isBlank()) ? "DCGovernment" : gov;
        Map<String, String> raw = new LinkedHashMap<>();
        YamlConfig sec = cfg.getConfigurationSection("tax.balance.brackets");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                // A decimal floor is a dotted path in Paper. Never turn an unresolved rate into zero.
                if (key.contains(".")) continue;
                raw.put(key, sec.getString(key, "0"));
            }
        }
        this.brackets = BalanceTaxBrackets.fromRawEntries(raw, log::warning);
        if (enabled) {
            log.info("Corporate balance tax enabled: " + brackets.size() + " bracket(s), government-account="
                    + governmentAccount);
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getGovernmentAccount() {
        return governmentAccount;
    }

    public @Nullable BalanceTaxBrackets.Bracket getBracket(BigDecimal balance) {
        return brackets.bracketAt(balance);
    }

    public BigDecimal getWeeklyRate(BigDecimal balance) {
        return brackets.weeklyRate(balance);
    }
}
