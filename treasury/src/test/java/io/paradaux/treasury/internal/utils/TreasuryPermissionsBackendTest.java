package io.paradaux.treasury.internal.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.paradaux.treasury.services.GroupResolver;
import io.paradaux.treasury.services.impl.NoopGroupResolver;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Coverage for the missing-permissions-backend fallback. The LuckPerms-backed
 * resolver depends on the running NeoForge/LuckPerms providers and is verified in the
 * live test matrix; these tests pin the fallback contract used when no backend is
 * available.
 */
class TreasuryPermissionsBackendTest {

    private static final UUID PLAYER = UUID.randomUUID();

    @Test
    void noopBackendReportsUnavailableAndNoGroupsOrExplicitGrants() {
        NoopGroupResolver resolver = new NoopGroupResolver();

        assertFalse(resolver.isAvailable());
        assertTrue(resolver.getGroups(PLAYER).isEmpty());
        assertFalse(resolver.isAfk(PLAYER, "afk", "true"));
        assertFalse(resolver.hasPermission(PLAYER, "treasury.balance"));
    }

    @Test
    void noopBackendPreservesCommandDefaultForUndefinedPermissions() {
        GroupResolver resolver = new NoopGroupResolver();

        // GroupResolver.hasPermission(uuid, node, fallback) must fall back to the
        // command default when the backend has no explicit decision.
        assertTrue(resolver.hasPermission(PLAYER, "treasury.balance", true));
        assertFalse(resolver.hasPermission(PLAYER, "treasury.eco.give", false));
        assertTrue(TreasuryPermissions.allowed(resolver, PLAYER, "treasury.balance", true));
        assertFalse(TreasuryPermissions.allowed(resolver, PLAYER, "treasury.eco.give", false));
    }

    @Test
    void consoleNullPlayerUsesTheDefaultTableRegardlessOfBackend() {
        GroupResolver resolver = new NoopGroupResolver();

        assertTrue(TreasuryPermissions.allowed(resolver, null, "treasury.balance", true));
        assertFalse(TreasuryPermissions.allowed(resolver, null, "treasury.gov.account.create", false));
    }

    @Test
    void noopBackendGroupValidationMatchesItsDocumentedContract() {
        NoopGroupResolver resolver = new NoopGroupResolver();

        assertTrue(resolver.isKnownGroup(null));
        assertTrue(resolver.isKnownGroup("staff"));
        assertFalse(resolver.isKnownGroup(""));
        assertFalse(resolver.isKnownGroup("   "));
        assertEquals(java.util.Set.of(), resolver.getGroups(null));
    }
}
