package io.paradaux.treasury.startup;

import io.paradaux.treasury.testsupport.IntegrationTestBase;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseClockIT extends IntegrationTestBase {
    @Test
    void poolAlignsSqlClockWithApplicationEvenWhenServerUsesAnotherZone() throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement();
             var row = statement.executeQuery("SELECT @@session.time_zone, TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(), NOW())")) {
            assertTrue(row.next());
            var now = OffsetDateTime.now(ZoneId.systemDefault());
            assertEquals(now.format(DateTimeFormatter.ofPattern("xxx")), row.getString(1));
            assertEquals(now.getOffset().getTotalSeconds(), row.getInt(2));
        }
    }
}
