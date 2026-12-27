package io.paradaux.treasury.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Singleton;
import io.paradaux.treasury.Treasury;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.api.MarketApi;
import io.paradaux.treasury.api.SalesQueryApi;
import io.paradaux.treasury.api.ShopQueryApi;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.elements.ElementsBridge;
import io.paradaux.treasury.elements.ServerShopAccounts;
import io.paradaux.treasury.elements.ShopToggleService;
import io.paradaux.treasury.events.FirstPlayerJoinEvent;
import io.paradaux.treasury.events.OnlinePlayerRosterListener;
import io.paradaux.treasury.events.PlayerLoginListener;
import io.paradaux.treasury.internal.api.MarketApiImpl;
import io.paradaux.treasury.internal.api.SalesQueryApiImpl;
import io.paradaux.treasury.internal.api.ShopQueryApiImpl;
import io.paradaux.treasury.internal.api.TaxApiImpl;
import io.paradaux.treasury.internal.api.TreasuryApiImpl;
import io.paradaux.treasury.internal.model.config.BalanceTaxConfiguration;
import io.paradaux.treasury.internal.model.config.SalaryConfiguration;
import io.paradaux.treasury.internal.model.config.SourceIncomeTaxConfiguration;
import io.paradaux.treasury.services.*;
import io.paradaux.treasury.services.cache.AccountRedirectCache;
import io.paradaux.treasury.services.cache.OnlinePlayerRoster;
import io.paradaux.treasury.services.cache.PersonalAccountCache;
import io.paradaux.treasury.services.cache.PluginSystemAccountCache;
import io.paradaux.treasury.services.impl.*;

/**
 * Treasury's domain-service bindings for the NeoForge port. Plugin/ConfigurationLoader/Message
 * and all {@code @ConfigurationComponent} singletons are bound by
 * {@link io.paradaux.hibernia.framework.guice.HiberniaModule HiberniaModule}.
 *
 * <p>Deferred for the base port: Vault, PlaceholderAPI, and ChestShop market tracking.</p>
 */
public class TreasuryModule extends AbstractModule {

    private final Treasury treasury;
    private final GroupResolver groupResolver;

    public TreasuryModule(Treasury treasury, GroupResolver groupResolver) {
        this.treasury = treasury;
        this.groupResolver = groupResolver;
    }

    @Override
    protected void configure() {
        bind(Treasury.class).toInstance(treasury);
        bind(GroupResolver.class).toInstance(groupResolver);

        // Caches
        bind(PluginSystemAccountCache.class).in(Singleton.class);
        bind(AccountRedirectCache.class).in(Singleton.class);
        bind(PersonalAccountCache.class).in(Singleton.class);
        bind(OnlinePlayerRoster.class).in(Singleton.class);

        // Domain services
        bind(AccountService.class).to(AccountServiceImpl.class).in(Singleton.class);
        bind(MembershipService.class).to(MembershipServiceImpl.class).in(Singleton.class);
        bind(LedgerService.class).to(LedgerServiceImpl.class).in(Singleton.class);
        bind(BytebinService.class).to(BytebinServiceImpl.class).in(Singleton.class);
        bind(DataExportService.class).to(DataExportServiceImpl.class).in(Singleton.class);
        bind(GovService.class).to(GovServiceImpl.class).in(Singleton.class);
        bind(FineWebhookService.class).to(FineWebhookServiceImpl.class).in(Singleton.class);
        bind(PlayerDirectoryService.class).to(PlayerDirectoryServiceImpl.class).in(Singleton.class);
        bind(AdminConfirmationService.class)
                .to(AdminConfirmationServiceImpl.class)
                .in(Singleton.class);
        bind(AuditService.class).to(AuditServiceImpl.class).in(Singleton.class);
        bind(AccountResolutionAuditService.class).in(Singleton.class);
        bind(ConfigReloadService.class).to(ConfigReloadServiceImpl.class).in(Singleton.class);
        bind(ConfigPublishService.class).to(ConfigPublishServiceImpl.class).in(Singleton.class);
        bind(EconomyNotifier.class).to(EconomyNotifierImpl.class).in(Singleton.class);

        // Tax API
        bind(SourceIncomeTaxConfiguration.class).in(Singleton.class);
        bind(BalanceTaxConfiguration.class).in(Singleton.class);
        bind(BalanceTaxService.class).to(BalanceTaxServiceImpl.class).in(Singleton.class);
        bind(TaxCycleRegistry.class).to(TaxCycleRegistryImpl.class).in(Singleton.class);
        bind(TaxApiImpl.class).in(Singleton.class);
        bind(TaxApi.class).to(TaxApiImpl.class).in(Singleton.class);
        bind(TaxWebhookService.class).to(TaxWebhookServiceImpl.class).in(Singleton.class);

        bind(TreasuryApiImpl.class).in(Singleton.class);
        bind(TreasuryApi.class).to(TreasuryApiImpl.class).in(Singleton.class);

        // Elements: Economy integration + ChestShop-compatible market registry APIs.
        bind(MarketApiImpl.class).in(Singleton.class);
        bind(MarketApi.class).to(MarketApiImpl.class).in(Singleton.class);
        bind(ShopQueryApiImpl.class).in(Singleton.class);
        bind(ShopQueryApi.class).to(ShopQueryApiImpl.class).in(Singleton.class);
        bind(SalesQueryApiImpl.class).in(Singleton.class);
        bind(SalesQueryApi.class).to(SalesQueryApiImpl.class).in(Singleton.class);
        bind(ElementsBridge.class).in(Singleton.class);
        bind(ServerShopAccounts.class).in(Singleton.class);
        bind(ShopToggleService.class).in(Singleton.class);

        // Government salaries — permission-group-based payouts on a timer.
        bind(SalaryConfiguration.class).in(Singleton.class);
        bind(SalaryService.class).to(SalaryServiceImpl.class).in(Singleton.class);

        // NeoForge listeners
        bind(FirstPlayerJoinEvent.class).in(Singleton.class);
        bind(PlayerLoginListener.class).in(Singleton.class);
        bind(WrappedService.class).to(WrappedServiceImpl.class).in(Singleton.class);
        bind(FeatureFlagApi.class).toInstance(key -> {
            var flags = io.paradaux.treasury.Treasury.featureFlagApi();
            return flags != null && flags.isEnabled(key);
        });
        bind(OnlinePlayerRosterListener.class).in(Singleton.class);
    }
}
