package io.paradaux.treasuryapi.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Singleton;
import com.google.inject.multibindings.OptionalBinder;
import io.paradaux.business.api.BusinessApi;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasuryapi.TreasuryAPI;
import io.paradaux.treasuryapi.commands.BusinessKeyHandler;
import io.paradaux.treasuryapi.commands.PersonalKeyHandler;
import io.paradaux.treasuryapi.commands.UiAccessHandler;
import io.paradaux.treasuryapi.services.ApiKeyService;
import io.paradaux.treasuryapi.services.DeveloperGrantService;
import io.paradaux.treasuryapi.services.ExplorerUiService;
import io.paradaux.treasuryapi.services.KeycloakAdminClient;
import io.paradaux.treasuryapi.services.PlayerGroupSync;
import io.paradaux.treasuryapi.services.impl.ApiKeyServiceImpl;
import io.paradaux.treasuryapi.services.impl.DeveloperGrantServiceImpl;
import io.paradaux.treasuryapi.services.impl.ExplorerUiServiceImpl;
import io.paradaux.treasuryapi.services.impl.KeycloakAdminClientImpl;

/** Plugin-specific bindings for TreasuryAPI on NeoForge. */
public class TreasuryAPIModule extends AbstractModule {

    private final TreasuryAPI plugin;
    private final TreasuryApi treasuryApi;
    private final BusinessApi businessApi;
    private final FeatureFlagApi featureFlags;

    public TreasuryAPIModule(
            TreasuryAPI plugin, TreasuryApi treasuryApi, BusinessApi businessApi, FeatureFlagApi featureFlags) {
        this.plugin = plugin;
        this.treasuryApi = treasuryApi;
        this.businessApi = businessApi;
        this.featureFlags = featureFlags;
    }

    @Override
    protected void configure() {
        bind(TreasuryAPI.class).toInstance(plugin);
        bind(TreasuryApi.class).toInstance(treasuryApi);
        bind(BusinessApi.class).toInstance(businessApi);
        bind(FeatureFlagApi.class).toInstance(featureFlags);

        bind(ApiKeyService.class).to(ApiKeyServiceImpl.class).in(Singleton.class);
        bind(ExplorerUiService.class).to(ExplorerUiServiceImpl.class).in(Singleton.class);
        bind(KeycloakAdminClient.class).to(KeycloakAdminClientImpl.class).in(Singleton.class);

        bind(DeveloperGrantService.class).to(DeveloperGrantServiceImpl.class).in(Singleton.class);

        // Command handlers
        bind(PersonalKeyHandler.class).in(Singleton.class);
        bind(BusinessKeyHandler.class).in(Singleton.class);
        bind(UiAccessHandler.class).in(Singleton.class);

        OptionalBinder.newOptionalBinder(binder(), PlayerGroupSync.class);

        try {
            if (isClassPresent("net.luckperms.api.LuckPerms")) {
                // GroupReconciliationTask resolves LuckPermsProvider lazily on each run:
                // the provider is not registered yet during mod construction.
                OptionalBinder.newOptionalBinder(binder(), PlayerGroupSync.class)
                        .setBinding()
                        .to(io.paradaux.treasuryapi.tasks.GroupReconciliationTask.class);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // LuckPerms optional; reconciliation stays disabled if its API is absent.
        }
    }

    private static boolean isClassPresent(String className) {
        try {
            Class.forName(className);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
