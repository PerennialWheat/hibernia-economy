package io.paradaux.treasury.internal.utils;

import io.paradaux.treasury.services.GroupResolver;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TreasuryPermissionsTest {
    @Test
    void explicitDecisionOverridesDefaultAndConsoleUsesVanillaLevel() {
        var groups = mock(GroupResolver.class);
        var id = UUID.randomUUID();
        when(groups.hasPermission(id, "default", true)).thenReturn(false);
        when(groups.hasPermission(id, "private", false)).thenReturn(true);
        assertFalse(TreasuryPermissions.allowed(groups, id, "default", true));
        verify(groups).hasPermission(id, "default", true);
        assertTrue(TreasuryPermissions.allowed(groups, id, "private", false));
        assertFalse(TreasuryPermissions.allowed(groups, null, "default", false));
        assertTrue(TreasuryPermissions.allowed(groups, null, "private", true));
    }
}
