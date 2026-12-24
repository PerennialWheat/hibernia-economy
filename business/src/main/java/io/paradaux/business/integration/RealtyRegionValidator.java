package io.paradaux.business.integration;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.services.RegionValidator;
import io.paradaux.business.threading.MainThreadAccess;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Validates region/plot ids against the Realty mod's {@code RealtyBackend} service
 * when Realty is installed. Reached reflectively so Business does not hard-depend
 * on Realty; when it is absent every lookup reports "no provider" (Optional.empty())
 * and the caller fails open.
 */
@Singleton
public class RealtyRegionValidator implements RegionValidator {

    private static final String BACKEND_CLASS = "io.github.md5sha256.realty.api.RealtyBackend";
    private static final String REALTY_CLASS = "io.github.md5sha256.realty.Realty";
    private static final Logger LOG = Logger.getLogger("Business");

    private final MainThreadAccess mainThread;
    private volatile Method getRegionState;
    private boolean resolutionAttempted;

    @Inject
    public RealtyRegionValidator(MainThreadAccess mainThread, HiberniaMod mod) {
        this.mainThread = mainThread;
    }

    @Override
    public Optional<Boolean> validate(String regionId) {
        Object backend = mainThread.read(this::resolveBackend);
        if (backend == null) {
            return Optional.empty();
        }
        Method method = getRegionState;
        if (method == null) {
            return Optional.empty();
        }
        List<UUID> worldUids = mainThread.read(this::collectWorldUids);
        try {
            for (UUID worldUid : worldUids) {
                Object state = method.invoke(backend, regionId, worldUid);
                if (state != null) {
                    return Optional.of(true);
                }
            }
            return Optional.of(false);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            LOG.log(Level.WARNING, "Realty region lookup failed for '" + regionId + "'; treating as unvalidated.", ex);
            return Optional.empty();
        }
    }

    private List<UUID> collectWorldUids() {
        List<UUID> uids = new ArrayList<>();
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return uids;
        for (ServerLevel level : server.getAllLevels()) {
            uids.add(UUID.nameUUIDFromBytes(
                    ("elements_economy:dimension:" + level.dimension().location()).getBytes(StandardCharsets.UTF_8)));
        }
        return uids;
    }

    private Object resolveBackend() {
        try {
            Class<?> backendClass = Class.forName(BACKEND_CLASS);
            Class<?> realtyClass = Class.forName(REALTY_CLASS);
            Object provider = realtyClass.getMethod("backend").invoke(null);
            if (provider == null) {
                return null;
            }
            if (!resolutionAttempted) {
                resolutionAttempted = true;
                getRegionState = backendClass.getMethod("getRegionState", String.class, UUID.class);
            }
            return provider;
        } catch (ClassNotFoundException ex) {
            return null;
        } catch (NoSuchMethodException ex) {
            resolutionAttempted = true;
            LOG.log(Level.WARNING, "RealtyBackend#getRegionState not found; HQ validation disabled.", ex);
            return null;
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }
}
