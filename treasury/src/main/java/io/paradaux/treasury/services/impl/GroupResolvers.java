package io.paradaux.treasury.services.impl;

import io.paradaux.treasury.services.GroupResolver;
import net.neoforged.fml.ModList;

import java.util.logging.Level;
import java.util.logging.Logger;

/** Selects the group resolver for the mods present at startup. */
public final class GroupResolvers {

    private static final String LUCKPERMS_MOD_ID = "luckperms";
    private static final String LUCKPERMS_RESOLVER =
            "io.paradaux.treasury.integration.luckperms.LuckPermsGroupResolver";

    private GroupResolvers() {}

    public static GroupResolver create(Logger logger) {
        if (isModLoaded(LUCKPERMS_MOD_ID)) {
            try {
                // Resolve by name so Treasury still boots when LuckPerms (and its API
                // classes) are not on the module path.
                Class<?> type = Class.forName(LUCKPERMS_RESOLVER);
                GroupResolver resolver = (GroupResolver) type.getDeclaredConstructor().newInstance();
                logger.info("LuckPerms integration active — group membership, salaries and permission nodes enabled.");
                return resolver;
            } catch (ReflectiveOperationException | LinkageError failure) {
                logger.log(
                        Level.WARNING,
                        "LuckPerms is installed but Treasury could not initialise its integration; "
                                + "falling back to no group resolution.",
                        failure);
            }
        }
        return new NoopGroupResolver();
    }

    private static boolean isModLoaded(String modId) {
        try {
            ModList modList = ModList.get();
            return modList != null && modList.isLoaded(modId);
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }
}
