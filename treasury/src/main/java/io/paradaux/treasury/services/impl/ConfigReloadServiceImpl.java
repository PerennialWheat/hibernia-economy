package io.paradaux.treasury.services.impl;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.configurator.ConfigurationLoader;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.internal.model.config.BalanceTaxConfiguration;
import io.paradaux.treasury.internal.model.config.CoreConfigValidation;
import io.paradaux.treasury.internal.model.config.LoggingConfiguration;
import io.paradaux.treasury.internal.model.config.SalaryConfiguration;
import io.paradaux.treasury.internal.model.config.SourceIncomeTaxConfiguration;
import io.paradaux.treasury.internal.model.config.TaxCycleConfiguration;
import io.paradaux.treasury.internal.utils.LoggingConfigurer;
import io.paradaux.treasury.services.ConfigPublishService;
import io.paradaux.treasury.services.ConfigReloadService;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

/**
 * NeoForge port of the default {@link ConfigReloadService}: re-reads config.yml
 * strictly, refreshes manual config snapshots, re-processes the live
 * {@code @ConfigurationComponent} instances in place and reloads messages.
 */
@Slf4j
@Singleton
public class ConfigReloadServiceImpl implements ConfigReloadService {

    private final Message message;
    private final ConfigurationLoader configurationLoader;
    private final SalaryConfiguration salaryConfiguration;
    private final BalanceTaxConfiguration balanceTaxConfiguration;
    private final SourceIncomeTaxConfiguration sourceIncomeTaxConfiguration;
    private final LoggingConfiguration loggingConfiguration;
    private final ConfigPublishService configPublishService;
    private final TaxCycleConfiguration taxCycleConfiguration;

    @Inject
    public ConfigReloadServiceImpl(
            Message message,
            ConfigurationLoader configurationLoader,
            SalaryConfiguration salaryConfiguration,
            BalanceTaxConfiguration balanceTaxConfiguration,
            SourceIncomeTaxConfiguration sourceIncomeTaxConfiguration,
            LoggingConfiguration loggingConfiguration,
            ConfigPublishService configPublishService,
            TaxCycleConfiguration taxCycleConfiguration) {
        this.message = message;
        this.configurationLoader = configurationLoader;
        this.salaryConfiguration = salaryConfiguration;
        this.balanceTaxConfiguration = balanceTaxConfiguration;
        this.sourceIncomeTaxConfiguration = sourceIncomeTaxConfiguration;
        this.loggingConfiguration = loggingConfiguration;
        this.configPublishService = configPublishService;
        this.taxCycleConfiguration = taxCycleConfiguration;
    }

    private String taxCycleSettings() {
        var c = taxCycleConfiguration;
        return List.of(
                        c.isDailyEnabled(),
                        c.getDailyHour(),
                        c.isWeeklyEnabled(),
                        c.getWeeklyHour(),
                        c.getWeeklyDayOfWeek(),
                        c.isMonthlyEnabled(),
                        c.getMonthlyHour(),
                        c.getMonthlyDayOfMonth())
                .toString();
    }

    @Override
    public synchronized void reloadAll() {
        // Parse strictly first so an invalid file cannot replace a working config.
        YamlConfig candidate = configurationLoader.readConfigStrict();
        CoreConfigValidation.validate(candidate);
        String taxCyclesBefore = taxCycleSettings();
        var salary = salaryConfiguration.prepareReload(candidate);
        var balanceTax = balanceTaxConfiguration.prepareReload(candidate);
        var sourceIncomeTax = sourceIncomeTaxConfiguration.prepareReload(candidate);

        configurationLoader.setConfig(candidate);
        message.reload();

        // Re-populate the @ConfigurationComponent singletons in place (same
        // instances injected into services).
        configurationLoader.getComponents().values()
                .forEach(component -> configurationLoader.processor().process(component, candidate));
        if (!taxCyclesBefore.equals(taxCycleSettings())) {
            log.warn("Tax cycle schedule changes take effect after restart.");
        }

        // Refresh the manually-parsed config POJOs.
        salaryConfiguration.publish(salary);
        balanceTaxConfiguration.publish(balanceTax);
        sourceIncomeTaxConfiguration.publish(sourceIncomeTax);

        LoggingConfigurer.apply(loggingConfiguration.getLevel());

        try {
            configPublishService.publish();
        } catch (RuntimeException e) {
            log.warn("Could not publish config to economy_config: {}", e.toString());
        }

        log.info("Configuration reloaded (config.yml + messages.properties).");
    }
}
