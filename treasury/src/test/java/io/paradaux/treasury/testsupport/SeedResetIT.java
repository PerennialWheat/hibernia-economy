package io.paradaux.treasury.testsupport;

import static org.junit.jupiter.api.Assertions.*;

import io.paradaux.hibernia.testsupport.db.TestDatabases;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class SeedResetIT extends IntegrationTestBase {
    @Test void resetsChangedRowsEvenWhenTheCountIsUnchanged() throws SQLException {
        try (var c = dataSource.getConnection(); var st = c.createStatement()) {
            assertTrue(st.executeUpdate("UPDATE firm_action SET description = 'test reset marker'") > 0);
            TestDatabases.reset(DATABASE);
            try (var rs = st.executeQuery("SELECT COUNT(*), SUM(description = 'test reset marker') FROM firm_action")) {
                assertTrue(rs.next());
                assertTrue(rs.getInt(1) > 0);
                assertEquals(0, rs.getInt(2));
            }
        }
    }
}
