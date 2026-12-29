package io.paradaux.hibernia.testsupport.db;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

class ResetDiagnosticsTest {
    @Test
    void lockTimeoutIdentifiesTableAndSurvivingHolderWithoutRetry() throws SQLException {
        var st = mock(Statement.class);
        var connection = mock(Connection.class);
        var query = mock(PreparedStatement.class);
        var result = mock(ResultSet.class);
        var timeout = new SQLException("timeout", "HY000", 1205);
        when(st.execute(anyString())).thenThrow(timeout);
        when(st.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(query);
        when(query.executeQuery()).thenReturn(result);
        when(result.next()).thenReturn(true, false);
        when(result.getString(2)).thenReturn("metadata holder");
        when(result.getLong(1)).thenReturn(42L);
        var failure = assertThrows(SQLException.class, () -> ResetDiagnostics.truncate(st, "firm"));
        assertSame(timeout, failure.getCause());
        assertEquals(1205, failure.getErrorCode());
        assertTrue(failure.getMessage().contains("TRUNCATE TABLE `firm`"));
        assertTrue(failure.getSuppressed()[0].getMessage().contains("metadata holder connection 42"));
        verify(st).execute(anyString());
        verify(query).setString(1, "firm");
        verify(query).close();
    }

    @Test
    void missingDiagnosticsPrivilegeDoesNotMaskDeadlock() throws SQLException {
        var st = mock(Statement.class);
        var deadlock = new SQLException("deadlock", "40001", 1213);
        when(st.execute(anyString())).thenThrow(deadlock);
        when(st.getConnection()).thenThrow(new SQLException("unavailable"));
        var failure = assertThrows(SQLException.class, () -> ResetDiagnostics.truncate(st, "firm"));
        assertSame(deadlock, failure.getCause());
        assertEquals("40001", failure.getSQLState());
        assertEquals("unavailable", failure.getSuppressed()[0].getMessage());
    }
}
