package io.paradaux.common;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Keep SQL NOW() on the same clock as LocalDateTime without requiring MariaDB zone tables. */
public final class LocalTimeDataSource extends HikariDataSource {
    private static final DateTimeFormatter OFFSET = DateTimeFormatter.ofPattern("xxx");
    private final Map<Connection, String> offsets = Collections.synchronizedMap(new WeakHashMap<>());

    public LocalTimeDataSource() {}

    public LocalTimeDataSource(HikariConfig config) {
        super(config);
    }

    private static final boolean TRACE_SERVER_SQL = Boolean.getBoolean("hibernia.traceServerSql");

    @Override
    public Connection getConnection() throws SQLException {
        if (TRACE_SERVER_SQL && "Server thread".equals(Thread.currentThread().getName())) {
            System.getLogger("Hibernia.SQL")
                    .log(
                            System.Logger.Level.WARNING,
                            "Server thread database checkout",
                            new Throwable("Checkout call site"));
        }
        Connection connection = super.getConnection();
        try {
            // A new Hikari proxy is allocated on every borrow. Cache only the physical
            // connection so steady-state checkouts do not incur an extra round trip.
            Connection physical = connection.unwrap(Connection.class);
            String offset = OffsetDateTime.now(java.time.ZoneId.systemDefault()).format(OFFSET);
            if (!offset.equals(offsets.get(physical))) {
                // Since MariaDB 11.6.2, locking a row changed after a consistent read can
                // raise ER_CHECKREAD. Hibernia relies on FOR UPDATE seeing the latest
                // committed row after waiting, while plain reads retain their snapshot.
                // Use the pre-11.6.2 semantics only on these sessions, never globally.
                try (var statement = connection.prepareStatement(
                        "SET SESSION time_zone = ? /*M!110602 , innodb_snapshot_isolation = OFF */")) {
                    statement.setString(1, offset);
                    statement.execute();
                }
                offsets.put(physical, offset);
            }
            return connection;
        } catch (SQLException | RuntimeException failure) {
            connection.close();
            throw failure;
        }
    }
}
