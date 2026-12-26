package io.paradaux.treasury.elements;

import java.util.HashMap;
import java.util.Map;

/** Server thread only. Reads cannot stall trades. An authorized write gates settlement until acknowledged. */
final class ShopRoutingChanges {
    private final Map<String, Object> pending = new HashMap<>();
    private final java.util.Set<String> blocked = new java.util.HashSet<>();

    Object begin(String id) {
        Object token = new Object();
        return pending.putIfAbsent(id, token) == null ? token : null;
    }

    Object removing(String id) {
        Object token = new Object();
        pending.put(id, token);
        blocked.add(id);
        return token;
    }

    boolean current(String id, Object token) {
        return token != null && pending.get(id) == token;
    }

    void writing(String id) {
        blocked.add(id);
    }

    boolean blocked(String id) {
        return blocked.contains(ServerShopAccounts.normalizeShopId(id));
    }

    boolean finish(String id, Object token, boolean committed) {
        if (!pending.remove(id, token)) return false;
        // An ambiguous write failure requires a successful reassignment or clear.
        if (committed) blocked.remove(id);
        return true;
    }
}
