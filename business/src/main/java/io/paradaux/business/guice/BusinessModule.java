package io.paradaux.business.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Singleton;
import io.paradaux.business.Business;
import io.paradaux.business.api.BusinessApi;
import io.paradaux.business.chat.FirmChatService;
import io.paradaux.business.chat.FirmChatServiceImpl;
import io.paradaux.business.integration.RealtyRegionValidator;
import io.paradaux.business.internal.api.BusinessApiImpl;
import io.paradaux.business.internal.model.config.BalanceTaxConfiguration;
import io.paradaux.business.internal.model.config.FirmConfiguration;
import io.paradaux.business.jobs.DirectDebitJob;
import io.paradaux.business.jobs.ExpireRequestsJob;
import io.paradaux.business.services.*;
import io.paradaux.business.services.impl.*;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.api.SalesQueryApi;
import io.paradaux.treasury.api.TreasuryApi;

/**
 * Business-specific Guice wiring: services, the public API, jobs, the Treasury
 * APIs and the two hand-rolled config singletons.
 */
public class BusinessModule extends AbstractModule {

    private final Business business;
    private final TreasuryApi treasuryApi;
    private final SalesQueryApi salesQueryApi;
    private final FeatureFlagApi featureFlags;

    public BusinessModule(
            Business business, TreasuryApi treasuryApi, SalesQueryApi salesQueryApi, FeatureFlagApi featureFlags) {
        this.business = business;
        this.treasuryApi = treasuryApi;
        this.salesQueryApi = salesQueryApi;
        this.featureFlags = featureFlags;
    }

    @Override
    protected void configure() {
        bind(Business.class).toInstance(business);
        bind(TreasuryApi.class).toInstance(treasuryApi);
        bind(SalesQueryApi.class).toInstance(salesQueryApi);
        bind(FeatureFlagApi.class).toInstance(featureFlags);

        bind(FirmAccountService.class).to(FirmAccountServiceImpl.class).in(Singleton.class);
        bind(FirmAreaShopService.class).to(FirmAreaShopServiceImpl.class).in(Singleton.class);
        bind(RegionValidator.class).to(RealtyRegionValidator.class).in(Singleton.class);
        bind(FirmRoleService.class).to(FirmRoleServiceImpl.class).in(Singleton.class);
        bind(FirmService.class).to(FirmServiceImpl.class).in(Singleton.class);
        bind(DisplacedFirmService.class).to(DisplacedFirmServiceImpl.class).in(Singleton.class);
        bind(FirmStaffService.class).to(FirmStaffServiceImpl.class).in(Singleton.class);
        bind(FirmTransactionService.class).to(FirmTransactionServiceImpl.class).in(Singleton.class);
        bind(FirmNotificationService.class)
                .to(FirmNotificationServiceImpl.class)
                .in(Singleton.class);
        bind(FirmSalesNotificationService.class)
                .to(FirmSalesNotificationServiceImpl.class)
                .in(Singleton.class);
        bind(FirmDisbandConfirmationService.class)
                .to(FirmDisbandConfirmationServiceImpl.class)
                .in(Singleton.class);
        bind(FirmRequestService.class).to(FirmRequestServiceImpl.class).in(Singleton.class);
        bind(FirmPlayerService.class).to(FirmPlayerServiceImpl.class).in(Singleton.class);
        bind(FirmPropertyService.class).to(FirmPropertyServiceImpl.class).in(Singleton.class);
        bind(FirmBalanceTaxService.class).to(FirmBalanceTaxServiceImpl.class).in(Singleton.class);
        bind(FirmPlayerNameIndex.class).to(FirmPlayerNameIndexImpl.class).in(Singleton.class);
        bind(FirmSuggestionCache.class).to(FirmSuggestionCacheImpl.class).in(Singleton.class);
        bind(OnlineRosterCache.class).to(OnlineRosterCacheImpl.class).in(Singleton.class);
        bind(FirmChatService.class).to(FirmChatServiceImpl.class).in(Singleton.class);
        bind(DirectDebitService.class).to(DirectDebitServiceImpl.class).in(Singleton.class);
        bind(DirectDebitStore.class).in(Singleton.class);
        bind(WrappedService.class).to(WrappedServiceImpl.class).in(Singleton.class);

        bind(BalanceTaxConfiguration.class).in(Singleton.class);
        bind(FirmConfiguration.class).in(Singleton.class);

        bind(BusinessApi.class).to(BusinessApiImpl.class).in(Singleton.class);

        bind(ExpireRequestsJob.class).in(Singleton.class);
        bind(DirectDebitJob.class).in(Singleton.class);
    }
}
