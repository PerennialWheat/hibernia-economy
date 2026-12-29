package io.paradaux.treasury.internal.model.config;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.treasury.Treasury;
import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class AtomicConfigurationReloadTest {
    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path directory;

    private YamlConfig config(String account, String rate, int salary) throws java.io.IOException {
        return YamlConfig.load(java.nio.file.Files.writeString(directory.resolve("config.yml"), """
                salaries:
                  enabled: true
                  government-account: %1$s
                  amount: {worker: %3$s}
                tax:
                  balance:
                    enabled: true
                    government-account: %1$s
                    brackets: {0: %2$s}
                  source-income-tax:
                    enabled: true
                    government-account: %1$s
                    default-rate: %2$s
                """.formatted(account, rate, salary)));
    }

    @Test
    void retainedSnapshotsStayConsistentAcrossReload() throws Exception {
        Treasury plugin = mock(Treasury.class);
        when(plugin.getConfig()).thenReturn(config("Old", "0.1", 12));
        var salary = new SalaryConfiguration(plugin);
        var balance = new BalanceTaxConfiguration(plugin);
        var income = new SourceIncomeTaxConfiguration(plugin);
        var captured = new CountDownLatch(1);
        var published = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var reader = executor.submit(() -> {
                var s = salary.snapshot();
                var b = balance.snapshot();
                var i = income.snapshot();
                captured.countDown();
                assertThat(published.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(s.governmentAccount()).isEqualTo("Old");
                assertThat(b.governmentAccount()).isEqualTo("Old");
                assertThat(b.getWeeklyRate(BigDecimal.TEN)).isEqualByComparingTo("0.1");
                assertThat(i.governmentAccount()).isEqualTo("Old");
                assertThat(i.getEffectiveRate("Plugin")).isEqualByComparingTo("0.1");
                return true;
            });
            try {
                assertThat(captured.await(5, TimeUnit.SECONDS)).isTrue();
                when(plugin.getConfig()).thenReturn(config("New", "0.2", 12));
                salary.reload();
                balance.reload();
                income.reload();
            } finally {
                published.countDown();
            }
            assertThat(reader.get(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(salary.getGovernmentAccount()).isEqualTo("New");
        assertThat(balance.getWeeklyRate(BigDecimal.TEN)).isEqualByComparingTo("0.2");
        assertThat(income.getEffectiveRate("Plugin")).isEqualByComparingTo("0.2");
    }

    @Test
    void malformedReloadsKeepEveryFieldOfThePreviousSnapshot() throws Exception {
        Treasury plugin = mock(Treasury.class);
        when(plugin.getConfig()).thenReturn(config("Old", "0.1", 12));
        var salary = new SalaryConfiguration(plugin);
        var balance = new BalanceTaxConfiguration(plugin);
        var income = new SourceIncomeTaxConfiguration(plugin);
        var oldSalary = salary.snapshot();
        var oldBalance = balance.snapshot();
        var oldIncome = income.snapshot();
        var invalid = config("New", "garbage", -1);
        when(plugin.getConfig()).thenReturn(invalid);
        assertThatIllegalArgumentException().isThrownBy(salary::reload);
        assertThatIllegalArgumentException().isThrownBy(balance::reload);
        assertThatIllegalArgumentException().isThrownBy(income::reload);
        assertThat(salary.snapshot()).isSameAs(oldSalary);
        assertThat(balance.snapshot()).isSameAs(oldBalance);
        assertThat(income.snapshot()).isSameAs(oldIncome);
    }

    @Test
    void snapshotsDefensivelyCopyTheirMaps() {
        var amounts = new java.util.HashMap<>(Map.of("worker", BigDecimal.TEN));
        var salary = new SalaryConfiguration.Snapshot(true, "Gov", 900, amounts, true, "afk", "true");
        var income = new SourceIncomeTaxConfiguration.Snapshot(true, BigDecimal.ZERO, "Gov", amounts);
        amounts.clear();
        assertThat(salary.amounts()).hasSize(1);
        assertThat(income.pluginRates()).hasSize(1);
        assertThatExceptionOfType(UnsupportedOperationException.class)
                .isThrownBy(() -> salary.amounts().clear());
    }
}
