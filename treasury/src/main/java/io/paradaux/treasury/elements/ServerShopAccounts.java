package io.paradaux.treasury.elements;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.internal.model.config.ElementsConfiguration;
import io.paradaux.treasury.mappers.ElementsServerShopAccountMapper;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;

/**
 * Per-shop Treasury account assignments for Elements server shops (the government-account
 * equivalent of ChestShop's {@code G:<name>} / {@code G:#<id>} shop owner). Only live, non-blocked
 * GOVERNMENT accounts may back a server shop; without an assignment server shops use the configured
 * server economy account or the shared SYSTEM account.
 */
@Singleton
public final class ServerShopAccounts {

    public enum ResolveError {
        NOT_FOUND,
        NOT_GOVERNMENT,
        BLOCKED
    }

    public record Resolution(Account account, ResolveError error, Integer expectedId) {
        Resolution(Account account, ResolveError error) {
            this(account, error, null);
        }

        public boolean ok() {
            return account != null;
        }
    }

    private final ElementsServerShopAccountMapper mapper;
    private final TreasuryApi api;
    private final ElementsConfiguration config;
    private final GroupResolver groups;

    @Inject
    public ServerShopAccounts(ElementsServerShopAccountMapper mapper, TreasuryApi api,
                              ElementsConfiguration config, GroupResolver groups) {
        this.mapper = mapper;
        this.api = api;
        this.config = config;
        this.groups = groups;
    }

    /** Mirrors Elements' server shop id normalisation (lower-case name, non [a-z0-9_-] -> _). */
    public static String normalizeShopId(String nameOrId) {
        if (nameOrId == null) return "";
        return nameOrId.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
    }

    /** The account id stored for this server shop, or null when none is assigned (no validation). */
    public Integer rawAccountId(String shopId) {
        String id = normalizeShopId(shopId);
        if (id.isEmpty()) return null;
        // Only a successful query returning no row permits fallback to SYSTEM.
        return mapper.findAccountId(id);
    }

    /** Assigned live GOVERNMENT account id for a server shop, or null when none is usable. */
    public Integer accountId(String shopId) {
        Integer stored = rawAccountId(shopId);
        if (stored == null) return null;
        try {
            Account account = api.getAccountById(stored);
            if (account == null
                    || account.getAccountType() != AccountType.GOVERNMENT
                    || account.isArchived()
                    || config.isGovernmentShopBlocked(account.getDisplayName())) {
                return null;
            }
        } catch (RuntimeException ex) {
            return null;
        }
        return stored;
    }

    /** Resolve a command token ({@code G:<name>}, {@code G:#<base36>}, {@code #<base36>}, name) to a usable government account. */
    public Resolution resolve(String token) {
        if (token == null || token.isBlank()) return new Resolution(null, ResolveError.NOT_FOUND);
        String text = token.trim();
        if (text.regionMatches(true, 0, "G:", 0, 2)) text = text.substring(2).trim();
        if (text.isEmpty()) return new Resolution(null, ResolveError.NOT_FOUND);
        Account account;
        try {
            if (text.startsWith("#")) {
                int id = Integer.parseInt(text.substring(1), 36);
                account = api.getAccountById(id);
            } else if (text.regionMatches(true, 0, "account:", 0, 8)) {
                int id = Integer.parseInt(text.substring(8));
                account = api.getAccountById(id);
            } else {
                account = api.getGovernmentAccountByName(text);
            }
        } catch (NumberFormatException ex) {
            return new Resolution(null, ResolveError.NOT_FOUND);
        }
        if (account == null) return new Resolution(null, ResolveError.NOT_FOUND);
        if (account.getAccountType() != AccountType.GOVERNMENT) {
            return new Resolution(null, ResolveError.NOT_GOVERNMENT);
        }
        if (account.isArchived()) return new Resolution(null, ResolveError.NOT_FOUND);
        if (config.isGovernmentShopBlocked(account.getDisplayName())) {
            return new Resolution(null, ResolveError.BLOCKED);
        }
        return new Resolution(account, null);
    }

    public void assign(String shopId, Account account) {
        mapper.upsert(normalizeShopId(shopId), account.getAccountId());
    }

    public void clear(String shopId) {
        String id = normalizeShopId(shopId);
        if (!id.isEmpty()) mapper.delete(id);
    }

    /** Staff bypass for managing server shop accounts. */
    public boolean isStaff(ServerPlayer player) {
        if (player == null) return false;
        return player.hasPermissions(2)
                || groups.hasPermission(player.getUUID(), "ChestShop.admin")
                || groups.hasPermission(player.getUUID(), "economy.shop.others")
                || groups.hasPermission(player.getUUID(), "economy.shop.admin");
    }

    record Current(Integer id, Account account) {}

    Current current(String shopId) {
        Integer id = rawAccountId(shopId);
        return new Current(id, id == null ? null : api.getAccountById(id));
    }

    boolean clearIfUnchanged(String shopId, Integer expected) {
        return expected == null ? rawAccountId(shopId) == null : mapper.deleteMatching(shopId, expected) == 1;
    }

    boolean canClear(ServerPlayer player, Account account) {
        if (isStaff(player) || groups.hasPermission(player.getUUID(), "ChestShop.government.*")) return true;
        return account != null && account.getAccountType() == AccountType.GOVERNMENT
                && account.getDisplayName() != null && !account.getDisplayName().isEmpty()
                && canUse(player, account);
    }

    private final ShopRoutingChanges changes = new ShopRoutingChanges();

    ShopRoutingChanges changes() {
        return changes;
    }

    /**
     * Whether the player may route a server shop through this government account: staff bypass,
     * or the per-account {@code ChestShop.government.<name>} permission node (a wildcard grant is
     * resolved by the permission backend, with explicit denies taking precedence).
     */
    public boolean canUse(ServerPlayer player, Account account) {
        if (player == null || account == null) return false;
        if (isStaff(player)) return true;
        String name = account.getDisplayName() == null ? "" : account.getDisplayName();
        return groups.hasPermission(player.getUUID(), "ChestShop.government." + name.toLowerCase(Locale.ROOT));
    }
}
