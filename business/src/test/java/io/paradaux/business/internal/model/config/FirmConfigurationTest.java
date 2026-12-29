package io.paradaux.business.internal.model.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.configurator.ConfigurationLoader;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import java.util.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FirmConfigurationTest {

    @Test
    void blockedTermsDefaultToEmptyAndReloadFromConfig() {
        FirmConfiguration config = new FirmConfiguration(loader, plugin);
        assertThat(config.getBlockedNameTerms()).isEmpty();
        when(cfg.getStringList("firm.name-filter.blocked-terms")).thenReturn(java.util.List.of("blocked phrase"));
        config.reload();
        assertThat(config.getBlockedNameTerms()).containsExactly("blocked phrase");
        when(cfg.getStringList("firm.name-filter.blocked-terms")).thenReturn(java.util.List.of());
        config.reload();
        assertThat(config.getBlockedNameTerms()).isEmpty();
    }

    @Mock
    HiberniaMod plugin;

    @Mock
    ConfigurationLoader loader;

    @Mock
    YamlConfig cfg;

    @BeforeEach
    void setUp() {
        // The constructor reads via plugin.logger() and loader.config().
        lenient().when(plugin.logger()).thenReturn(Logger.getLogger("FirmConfigurationTest"));
        lenient().when(loader.config()).thenReturn(cfg);
    }

    @Test
    void explorerUrlMustBeHttps() {
        when(cfg.getString("sales.explorer-url", "")).thenReturn("http://explorer.example");
        FirmConfiguration config = new FirmConfiguration(loader, plugin);
        assertThat(config.hasSalesExplorerUrl()).isFalse();

        when(cfg.getString("sales.explorer-url", "")).thenReturn("javascript:alert(1)");
        config.reload();
        assertThat(config.hasSalesExplorerUrl()).isFalse();

        when(cfg.getString("sales.explorer-url", "")).thenReturn("https://explorer.example");
        config.reload();
        assertThat(config.getSalesExplorerUrl()).isEqualTo("https://explorer.example");
    }

    @Test
    void defaultsToThreeWhenUnset() {
        when(cfg.getInt("firm.owned-limit", 3)).thenReturn(3);
        FirmConfiguration config = new FirmConfiguration(loader, plugin);
        assertThat(config.getOwnedFirmLimit()).isEqualTo(3);
        assertThat(config.hasOwnedFirmLimit()).isTrue();
    }

    @Test
    void honoursAConfiguredLimit() {
        when(cfg.getInt("firm.owned-limit", 3)).thenReturn(10);
        FirmConfiguration config = new FirmConfiguration(loader, plugin);
        assertThat(config.getOwnedFirmLimit()).isEqualTo(10);
        assertThat(config.hasOwnedFirmLimit()).isTrue();
    }

    @Test
    void zeroOrBelowMeansUnlimited() {
        when(cfg.getInt("firm.owned-limit", 3)).thenReturn(0);
        FirmConfiguration zero = new FirmConfiguration(loader, plugin);
        assertThat(zero.hasOwnedFirmLimit()).isFalse();
        assertThat(zero.getOwnedFirmLimit()).isEqualTo(0);

        when(cfg.getInt("firm.owned-limit", 3)).thenReturn(-1);
        FirmConfiguration negative = new FirmConfiguration(loader, plugin);
        assertThat(negative.hasOwnedFirmLimit()).isFalse();
    }
}
