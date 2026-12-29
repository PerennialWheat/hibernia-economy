package io.paradaux.business.internal.model.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.configurator.ConfigurationLoader;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Real-YAML parsing tests for {@link BalanceTaxConfiguration} (PAR-272).
 *
 * <p>The mock-based {@link BalanceTaxConfigurationTest} stubs an already-parsed
 * {@code YamlConfig}, so it cannot catch the decimal-bracket-key bug —
 * that bug lived in how YAML/Bukkit parse the bracket <em>keys</em>. These tests
 * load actual YAML so the key parsing is exercised.
 */
@ExtendWith(MockitoExtension.class)
class BalanceTaxConfigurationYamlTest {

    @Mock
    HiberniaMod plugin;

    @Mock
    ConfigurationLoader loader;

    @BeforeEach
    void setUp() {
        lenient().when(plugin.logger()).thenReturn(Logger.getLogger("BalanceTaxConfigurationYamlTest"));
    }

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path directory;

    private YamlConfig yaml(String s) {
        try {
            return YamlConfig.load(java.nio.file.Files.writeString(directory.resolve("config.yml"), s));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private BalanceTaxConfiguration load(YamlConfig cfg) {
        when(loader.config()).thenReturn(cfg);
        return new BalanceTaxConfiguration(loader, plugin);
    }

    @Test
    void integerBracketKeys_takeEffect_evenWhenDifferentFromTheDefaults() {
        // Custom rates that DON'T match DEFAULT_BRACKETS, so a silent fallback to the
        // defaults (the decimal-key bug) would fail this — proving the edit took effect.
        BalanceTaxConfiguration cfg = load(yaml("tax:\n" + "  balance:\n"
                + "    enabled: true\n"
                + "    brackets:\n"
                + "      0: 0.0\n"
                + "      150000: 0.05\n"));

        assertThat(cfg.getWeeklyRate(new BigDecimal("100000"))).isEqualByComparingTo("0");
        assertThat(cfg.getWeeklyRate(new BigDecimal("150000"))).isEqualByComparingTo("0.05");
        assertThat(cfg.getWeeklyRate(new BigDecimal("999999"))).isEqualByComparingTo("0.05");
    }

    @Test
    void shippedConfigYml_usesFlatWholeNumberBracketKeys_andParsesEndToEnd() throws Exception {
        YamlConfig y;
        try (InputStream in = getClass().getResourceAsStream("/config.yml")) {
            assertThat(in).as("config.yml on classpath").isNotNull();
            y = yaml(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        YamlConfig sec = y.getConfigurationSection("tax.balance.brackets");
        assertThat(sec).isNotNull();
        assertThat(sec.getKeys(false)).containsExactlyInAnyOrder("0", "100000", "200000", "300000", "500000");
        assertThat(sec.getString("100000")).isEqualTo("0.01");
        assertThat(sec.getString("500000")).isEqualTo("0.018");

        BalanceTaxConfiguration cfg = load(y);
        assertThat(cfg.getWeeklyRate(new BigDecimal("99999"))).isEqualByComparingTo("0");
        assertThat(cfg.getWeeklyRate(new BigDecimal("100000"))).isEqualByComparingTo("0.01");
        assertThat(cfg.getWeeklyRate(new BigDecimal("250000"))).isEqualByComparingTo("0.012");
        assertThat(cfg.getWeeklyRate(new BigDecimal("400000"))).isEqualByComparingTo("0.014");
        assertThat(cfg.getWeeklyRate(new BigDecimal("1000000"))).isEqualByComparingTo("0.018");
    }

    @Test
    void decimalFloorDoesNotShadowAValidIntegerBracket() {
        var cfg = load(yaml("""
                tax:
                  balance:
                    enabled: true
                    brackets:
                      0: 0.03
                      '150000.00': 0.05
                """));
        assertThat(cfg.getWeeklyRate(new BigDecimal("200000"))).isEqualByComparingTo("0.03");
    }

    @Test
    void decimalBracketKeys_areSilentlyIgnored_andFallBackToDefaults() {
        // A decimal key like `150000.00` parses as a nested path, so the bracket's rate
        // reads back as a section, throws, and is dropped; with every bracket dropped the
        // loader falls back to DEFAULT_BRACKETS — a custom rate is silently lost.
        BalanceTaxConfiguration cfg = load(yaml("tax:\n" + "  balance:\n"
                + "    enabled: true\n"
                + "    brackets:\n"
                + "      0.00: 0.0\n"
                + "      150000.00: 0.05\n"));

        assertThat(cfg.getWeeklyRate(new BigDecimal("150000"))).isEqualByComparingTo("0.01");
        assertThat(cfg.getWeeklyRate(new BigDecimal("1000000"))).isEqualByComparingTo("0.018");
    }
}
