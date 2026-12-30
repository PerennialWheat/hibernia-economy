package io.paradaux.treasury.elements;

import com.google.inject.Inject;
import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.EconomyService;
import com.tac5studios.elementsvault.shop.ShopInfo;
import com.tac5studios.elementsvault.shop.ShopRegistry;
import com.tac5studios.elementsvault.shop.ShopSettings;
import com.tac5studios.elementsvault.shop.ShopToggleHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.MarketApi;
import io.paradaux.treasury.api.ShopQueryApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.mappers.ShopQueryMapper;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Implements /chestshop toggle and /find toggle against Elements shops. */
public final class ShopToggleService {

    private final ElementsBridge bridge;
    private final MarketApi market;
    private final ShopQueryApi shopQuery;
    private final GroupResolver groups;
    private final TreasuryApi api;
    private final ShopQueryMapper shopQueryMapper;
    private final Message message;

    @Inject
    public ShopToggleService(ElementsBridge bridge, MarketApi market, ShopQueryApi shopQuery, GroupResolver groups,
                             TreasuryApi api, ShopQueryMapper shopQueryMapper, Message message) {
        this.bridge = bridge;
        this.market = market;
        this.shopQuery = shopQuery;
        this.groups = groups;
        this.api = api;
        this.shopQueryMapper = shopQueryMapper;
        this.message = message;
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
    }

    private void onServerStarted(ServerStartedEvent event) {
        try {
            EconomyAPI.get().flatMap(EconomyService::shopSettings).ifPresent(settings -> {
                settings.setToggleHandler(new ShopToggleHandler() {
                    @Override
                    public void visibility(ServerPlayer player, boolean visible) {
                        ShopToggleService.this.visibility(player, visible);
                    }

                    @Override
                    public void hologram(ServerPlayer player, boolean visible) {
                        ShopToggleService.this.hologram(player, visible);
                    }

                    @Override
                    public void preview(ServerPlayer player, boolean visible) {
                        ShopToggleService.this.preview(player, visible);
                    }
                });
                settings.setPreviewPreferenceStore(new Preferences(settings));
            });
        } catch (RuntimeException ignored) {
            // Elements API disabled; /chestshop toggle still works against its own storage
        }
    }

    /** Elements caches the immediate default. Apply a stored override only if no newer toggle won. */
    private final class Preferences implements ShopSettings.PreviewPreferenceStore {
        private final ShopSettings settings;
        private final java.util.Set<UUID> loading = new java.util.HashSet<>();
        private UUID applying;

        Preferences(ShopSettings settings) {
            this.settings = settings;
        }

        @Override
        public Boolean get(UUID player) {
            if (loading.add(player)) {
                bridge.registryWriter().submit(() -> shopQuery.previewPreference(player), (value, failure) -> {
                    if (!loading.remove(player) || failure != null || value == null) return;
                    // Elements evicts this preference on logout. Don't repopulate it for an offline viewer.
                    var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
                    if (server == null || server.getPlayerList().getPlayer(player) == null) return;
                    applying = player;
                    try {
                        settings.setPreviewEnabled(player, value);
                    } finally {
                        applying = null;
                    }
                });
            }
            return null;
        }

        @Override
        public boolean previewPending(UUID player) {
            return loading.contains(player);
        }

        @Override
        public void set(UUID player, boolean visible) {
            if (player.equals(applying)) return;
            loading.remove(player);
            bridge.registryWriter().submit(() -> {
                market.setPreviewPreference(player, visible);
                return true;
            }, (saved, failure) -> {
                if (failure != null) {
                    var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
                    var online = server == null ? null : server.getPlayerList().getPlayer(player);
                    if (online != null) send(online, "find.no-search");
                }
            });
        }
    }

    public void visibility(ServerPlayer player, boolean visible) {
        toggleShop(player, visible, true);
    }

    public void hologram(ServerPlayer player, boolean visible) {
        toggleShop(player, visible, false);
    }

    private void toggleShop(ServerPlayer player, boolean value, boolean visibility) {
        BlockPos pos = target(player);
        if (pos == null) {
            send(player, "shop.sign-target");
            return;
        }
        Optional<ShopRegistry> registry = EconomyAPI.get().flatMap(EconomyService::shopRegistry);
        ShopInfo shop = registry.flatMap(r -> r.at(player.level().dimension(), pos)).orElse(null);
        if (shop == null) {
            send(player, "shop.sign-target");
            return;
        }
        boolean admin = player.hasPermissions(2)
                || groups.hasPermission(player.getUUID(), "ChestShop.admin")
                || groups.hasPermission(player.getUUID(), "economy.shop.others")
                || groups.hasPermission(player.getUUID(), "economy.shop.admin");
        UUID owner = shop.owner();
        UUID actor = player.getUUID();
        if (!admin && owner != null && !actor.equals(owner) && ElementsIds.isAccountUuid(owner)) {
            var dimension = player.level().dimension();
            bridge.registryWriter().submit(() -> accountAccess(actor, owner), (access, failure) -> {
                if (player.hasDisconnected()) return;
                var current = EconomyAPI.get().flatMap(EconomyService::shopRegistry)
                        .flatMap(r -> r.at(dimension, pos)).orElse(null);
                boolean allowed = access != null && (access.direct() || (access.permission() != null
                        && groups.hasPermission(actor, access.permission())));
                if (failure != null || !allowed || current == null || !current.id().equals(shop.id())
                        || current.source() != shop.source() || !owner.equals(current.owner())) {
                    send(player, "shop.sign-no-access");
                    return;
                }
                applyToggle(player, current, value, visibility);
            });
            return;
        }
        if (!admin && !actor.equals(owner)) {
            send(player, "shop.sign-no-access");
            return;
        }
        applyToggle(player, shop, value, visibility);
    }

    private void applyToggle(ServerPlayer player, ShopInfo shop, boolean value, boolean visibility) {
        Optional<ShopSettings> settings = EconomyAPI.get().flatMap(EconomyService::shopSettings);
        if (settings.isEmpty()) {
            send(player, "find.no-search");
            return;
        }
        boolean changed = visibility ? settings.get().setVisible(shop.source(), shop.id(), value)
                : settings.get().setHologram(shop.source(), shop.id(), value);
        if (!changed) {
            send(player, "shop.not-registered");
            return;
        }
        bridge.sync().syncShopById(shop.source(), shop.id());
        send(player, visibility ? "shop.visibility-set" : "shop.hologram-set",
                "value", value ? "shown" : "hidden");
    }

    private void send(ServerPlayer player, String key, Object... pairs) {
        player.sendSystemMessage(io.paradaux.hibernia.framework.platform.MinecraftText.toMinecraft(
                message.componentOr(key, ShopMessages.fallback(key),
                        ShopMessages.withPrefix(message, key, pairs))));
    }

    public void preview(ServerPlayer player, boolean visible) {
        Optional<ShopSettings> settings = EconomyAPI.get().flatMap(EconomyService::shopSettings);
        if (settings.isEmpty()) {
            send(player, "find.no-search");
            return;
        }
        // Elements routes this through the registered preference store (the DB) when present.
        settings.get().setPreviewEnabled(player.getUUID(), visible);
        send(player, "shop.preview-set", "value", visible ? "shown" : "hidden");
    }

    private record Access(boolean direct, String permission) {}

    private Access accountAccess(UUID actor, UUID owner) {
        int accountId = ElementsIds.accountIdFromUuid(owner);
        var account = api.getAccountById(accountId);
        if (account == null || account.isArchived()) return null;
        if (actor.equals(account.getOwnerUuid())) return new Access(true, null);
        if (account.getAccountType() == AccountType.GOVERNMENT) {
            String name = account.getDisplayName() == null ? "" : account.getDisplayName().toLowerCase(Locale.ROOT);
            return name.isEmpty() ? null : new Access(false, "ChestShop.government." + name);
        }
        if (account.getAccountType() == AccountType.BUSINESS && shopQueryMapper.countFirmAccess(accountId, actor) > 0) {
            return new Access(true, null);
        }
        return null;
    }

    private static BlockPos target(ServerPlayer player) {
        HitResult hit = player.pick(5.0d, 0f, false);
        return hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b.getBlockPos() : null;
    }
}
