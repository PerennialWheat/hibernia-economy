package io.github.md5sha256.realty.neoforge;

import io.paradaux.treasury.api.TreasuryApi;
import org.jetbrains.annotations.Nullable;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reaches Treasury's in-process API without a compile-time dependency on the Treasury mod class:
 * {@code io.paradaux.treasury.Treasury.api()} is invoked reflectively and the returned object is
 * used through the public {@link TreasuryApi} interface (provided at runtime by the Treasury mod).
 */
public final class TreasuryBridge {

    private static final Logger LOG = Logger.getLogger("Realty");
    private static volatile @Nullable TreasuryApi cached;
    private static volatile boolean failureLogged;

    private TreasuryBridge() {
    }

    public static @Nullable TreasuryApi api() {
        TreasuryApi current = cached;
        if (current != null) {
            return current;
        }
        try {
            Class<?> treasury = Class.forName("io.paradaux.treasury.Treasury");
            Object api = treasury.getMethod("api").invoke(null);
            if (api instanceof TreasuryApi treasuryApi) {
                cached = treasuryApi;
                failureLogged = false;
                return treasuryApi;
            }
        } catch (Throwable failure) {
            if (!failureLogged) {
                failureLogged = true;
                LOG.log(Level.WARNING, "Treasury API is not available yet; economy operations are disabled until it is: "
                        + failure.getMessage());
            }
        }
        return null;
    }

    public static void reset() {
        cached = null;
        failureLogged = false;
    }
}
