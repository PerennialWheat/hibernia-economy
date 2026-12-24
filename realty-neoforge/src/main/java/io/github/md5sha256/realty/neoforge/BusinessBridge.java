package io.github.md5sha256.realty.neoforge;

import io.paradaux.business.api.BusinessApi;
import io.paradaux.business.model.Firm;
import org.jetbrains.annotations.Nullable;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reaches Business's API reflectively. This class is only ever loaded when the Business mod is
 * present (callers check {@code ModList.get().isLoaded("business")} first), so the optional
 * {@code business-api} types it mentions are never resolved without Business installed.
 */
public final class BusinessBridge {

    private static final Logger LOG = Logger.getLogger("Realty");
    private static volatile @Nullable BusinessApi cached;
    private static volatile boolean failureLogged;

    private BusinessBridge() {
    }

    public static @Nullable BusinessApi api() {
        BusinessApi current = cached;
        if (current != null) {
            return current;
        }
        try {
            Class<?> business = Class.forName("io.paradaux.business.Business");
            Object api = business.getMethod("api").invoke(null);
            if (api instanceof BusinessApi businessApi) {
                cached = businessApi;
                failureLogged = false;
                return businessApi;
            }
        } catch (Throwable failure) {
            if (!failureLogged) {
                failureLogged = true;
                LOG.log(Level.WARNING, "Business API could not be reached: " + failure.getMessage());
            }
        }
        return null;
    }

    public static @Nullable Firm firmByName(String name) {
        BusinessApi api = api();
        if (api == null) {
            return null;
        }
        try {
            return api.firms().getFirmByName(name);
        } catch (RuntimeException failure) {
            return null;
        }
    }

    public static @Nullable Firm firmByAccountId(int accountId) {
        BusinessApi api = api();
        if (api == null) {
            return null;
        }
        try {
            return api.firms().getFirmByAccountId(accountId);
        } catch (RuntimeException failure) {
            return null;
        }
    }
}
