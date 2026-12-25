package io.paradaux.treasuryrestapi;

import static org.assertj.core.api.Assertions.assertThat;

import io.paradaux.common.LocalTimeDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DatabaseConfigurationTest {
    @Test
    void configuresSessionAwarePoolAndRetainsHikariSettings() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
                .withUserConfiguration(DatabaseConfiguration.class)
                .withPropertyValues(
                        "spring.datasource.url=jdbc:mariadb://localhost/test",
                        "spring.datasource.username=example",
                        "spring.datasource.hikari.maximum-pool-size=9")
                .run(context -> {
                    assertThat(context).hasSingleBean(LocalTimeDataSource.class);
                    var pool = context.getBean(LocalTimeDataSource.class);
                    assertThat(pool.getJdbcUrl()).isEqualTo("jdbc:mariadb://localhost/test");
                    assertThat(pool.getUsername()).isEqualTo("example");
                    assertThat(pool.getMaximumPoolSize()).isEqualTo(9);
                });
    }
}
