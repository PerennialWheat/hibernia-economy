package io.paradaux.treasury.services.impl;

import io.paradaux.treasury.services.GroupResolver;

import java.util.Set;
import java.util.UUID;

/** Fallback resolver used when no supported permissions backend is installed. */
public final class NoopGroupResolver implements GroupResolver {

    @Override
    public Set<String> getGroups(UUID uuid) {
        return Set.of();
    }

    @Override
    public boolean isKnownGroup(String group) {
        // No group registry is available, so accept any non-blank token.
        return group == null || !group.isBlank();
    }

    @Override
    public boolean isAfk(UUID uuid, String contextKey, String contextValue) {
        return false;
    }

    @Override
    public boolean hasPermission(UUID uuid, String permission) {
        return false;
    }

    @Override
    public boolean isAvailable() {
        return false;
    }
}
