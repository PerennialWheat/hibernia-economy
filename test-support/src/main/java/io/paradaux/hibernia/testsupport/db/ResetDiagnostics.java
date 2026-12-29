package io.paradaux.hibernia.testsupport.db;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

final class ResetDiagnostics {
    private ResetDiagnostics() {}

    static String q(String identifier) {
        return '`' + identifier.replace("`", "``") + '`';
    }

    // On a failed reset only. Never log SQL text from other sessions or retry a partial reset.
    static void truncate(Statement st, String table) throws SQLException {
        String sql = "TRUNCATE TABLE " + q(table);
        try {
            st.execute(sql);
        } catch (SQLException failure) {
            SQLException context = new SQLException(
                    "Test reset failed at " + sql, failure.getSQLState(), failure.getErrorCode(), failure);
            if (failure.getErrorCode() == 1205 || failure.getErrorCode() == 1213) {
                try (PreparedStatement locks = st.getConnection().prepareStatement("""
                        SELECT DISTINCT t.PROCESSLIST_ID, 'metadata holder'
                        FROM performance_schema.metadata_locks l
                        JOIN performance_schema.threads t ON t.THREAD_ID = l.OWNER_THREAD_ID
                        WHERE l.OBJECT_SCHEMA = DATABASE() AND l.OBJECT_NAME = ?
                          AND l.LOCK_STATUS = 'GRANTED' AND t.PROCESSLIST_ID <> CONNECTION_ID()
                        UNION ALL
                        SELECT x.trx_mysql_thread_id, 'active transaction'
                        FROM information_schema.INNODB_TRX x
                        JOIN information_schema.PROCESSLIST p ON p.ID = x.trx_mysql_thread_id
                        WHERE p.DB = DATABASE() AND p.ID <> CONNECTION_ID()
                        LIMIT 10""")) {
                    locks.setQueryTimeout(2);
                    locks.setString(1, table);
                    try (ResultSet rs = locks.executeQuery()) {
                        if (!rs.next()) {
                            context.addSuppressed(new SQLException(
                                    "No visible holders or transactions. Metadata lock instrumentation may be off."));
                        } else {
                            do {
                                context.addSuppressed(new SQLException("Observed after reset failure: "
                                        + rs.getString(2) + " connection " + rs.getLong(1)));
                            } while (rs.next());
                        }
                    }
                } catch (SQLException unavailable) {
                    context.addSuppressed(unavailable);
                }
            }
            throw context;
        }
    }
}
