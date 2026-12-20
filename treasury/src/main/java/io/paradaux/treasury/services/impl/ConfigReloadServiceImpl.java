package io.paradaux.treasury.services.impl;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.configurator.ConfigurationLoader;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.internal.model.config.BalanceTaxConfiguration;
import io.paradaux.treasury.internal.model.config.LoggingConfiguration;
import io.paradaux.treasury.internal.model.config.SalaryConfiguration;
import io.paradaux.treasury.internal.model.config.SourceIncomeTaxConfiguration;
import io.paradaux.treasury.internal.utils.LoggingConfigurer;
import io.paradaux.treasury.services.ConfigPublishService;
import io.paradaux.treasury.services.ConfigReloadService;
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

    @Inject
    public ConfigReloadServiceImpl(
            Message message,
            ConfigurationLoader configurationLoader,
            SalaryConfiguration salaryConfiguration,
            BalanceTaxConfiguration balanceTaxConfiguration,
            SourceIncomeTaxConfiguration sourceIncomeTaxConfiguration,
            LoggingConfiguration loggingConfiguration,
            ConfigPublishService configPublishService) {
        this.message = message;
        this.configurationLoader = configurationLoader;
        this.salaryConfiguration = salaryConfiguration;
        this.balanceTaxConfiguration = balanceTaxConfiguration;
        this.sourceIncomeTaxConfiguration = sourceIncomeTaxConfiguration;
        this.loggingConfiguration = loggingConfiguration;
        this.configPublishService = configPublishService;
    }

    @Override
    public synchronized void reloadAll() {
        // Parse strictly first so an invalid file cannot replace a working config.
        YamlConfig candidate = configurationLoader.readConfigStrict();
        var salary = salaryConfiguration.prepareReload(candidate);
        var balanceTax = balanceTaxConfiguration.prepareReload(candidate);
        var sourceIncomeTax = sourceIncomeTaxConfiguration.prepareReload(candidate);

        configurationLoader.setConfig(candidate);
        message.reload();

        // Re-populate the @ConfigurationComponent singletons in place (same
        // instances injected into services).
        configurationLoader.getComponents().values()
                .forEach(component -> configurationLoader.processor().process(component, candidate));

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
