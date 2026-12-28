package io.paradaux.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zaxxer.hikari.HikariConfig;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class LocalTimeDataSourceTest {
    @Test
    void retriesFailedSetupAndReusesConfiguredPhysicalConnection() throws SQLException {
        DataSource source = mock(DataSource.class);
        Connection physical = mock(Connection.class);
        PreparedStatement setup = mock(PreparedStatement.class);
        when(source.getConnection()).thenReturn(physical);
        when(physical.isValid(org.mockito.ArgumentMatchers.anyInt())).thenReturn(true);
        when(physical.getAutoCommit()).thenReturn(true);
        when(physical.prepareStatement(startsWith("SET SESSION time_zone = ?"))).thenReturn(setup);
        when(setup.execute())
                .thenThrow(new SQLException("session setup failed"))
                .thenReturn(false);

        HikariConfig config = new HikariConfig();
        config.setDataSource(source);
        config.setMaximumPoolSize(1);
        config.setConnectionTimeout(2000);
        try (var pool = new LocalTimeDataSource(config)) {
            SQLException failure = assertThrows(SQLException.class, pool::getConnection);
            assertEquals("session setup failed", failure.getMessage());
            assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
            for (int borrow = 0; borrow < 2; borrow++) {
                try (Connection connection = pool.getConnection()) {
                    assertSame(physical, connection.unwrap(Connection.class));
                }
            }
            String offset = OffsetDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("xxx"));
            verify(setup, times(2)).setString(1, offset);
            verify(setup, times(2)).execute();
        }
    }
}
