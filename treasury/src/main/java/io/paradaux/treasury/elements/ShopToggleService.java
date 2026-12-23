package io.paradaux.treasury.elements;

import com.google.inject.Inject;
import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.EconomyService;
import com.tac5studios.elementsvault.shop.ShopInfo;
import com.tac5studios.elementsvault.shop.ShopRegistry;
import com.tac5studios.elementsvault.shop.ShopSettings;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.MarketApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.mappers.ShopQueryMapper;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Implements /chestshop toggle and /find toggle against Elements shops. */
public final class ShopToggleService {

    private final ElementsBridge bridge;
    private final MarketApi market;
    private final GroupResolver groups;
    private final TreasuryApi api;
    private final ShopQueryMapper shopQueryMapper;
    private final Message message;

    @Inject
    public ShopToggleService(ElementsBridge bridge, MarketApi market, GroupResolver groups, TreasuryApi api,
                             ShopQueryMapper shopQueryMapper, Message message) {
        this.bridge = bridge;
        this.market = market;
        this.groups = groups;
        this.api = api;
        this.shopQueryMapper = shopQueryMapper;
        this.message = message;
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
                || groups.hasPermission(player.getUUID(), "economy.shop.others");
        boolean owner = canManageShop(player, shop);
        if (!owner && !admin) {
            send(player, "shop.sign-no-access");
            return;
        }
        Optional<ShopSettings> settings = EconomyAPI.get().flatMap(EconomyService::shopSettings);
        if (settings.isEmpty()) {
            send(player, "shop.settings-unavailable");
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
                message.componentOr(key, ShopMessages.fallback(key), pairs)));
    }

    public void preview(ServerPlayer player, boolean visible) {
        Optional<ShopSettings> settings = EconomyAPI.get().flatMap(EconomyService::shopSettings);
        if (settings.isEmpty()) {
            send(player, "find.no-search");
            return;
        }
        settings.get().setPreviewEnabled(player.getUUID(), visible);
        market.setPreviewPreference(player.getUUID(), visible);
        send(player, "shop.preview-set", "value", visible ? "shown" : "hidden");
    }

    /** Owner (player UUID, firm member/proprietor, or government account permission holder). */
    private boolean canManageShop(ServerPlayer player, ShopInfo shop) {
        UUID owner = shop.owner();
        if (owner == null) return false;
        if (owner.equals(player.getUUID())) return true;
        if (!ElementsIds.isAccountUuid(owner)) return false;
        int accountId = ElementsIds.accountIdFromUuid(owner);
        Account account;
        try {
            account = api.getAccountById(accountId);
        } catch (RuntimeException ex) {
            return false;
        }
        if (account == null) return false;
        if (account.getOwnerUuid() != null && account.getOwnerUuid().equals(player.getUUID())) return true;
        if (account.getAccountType() == AccountType.GOVERNMENT) {
            String name = account.getDisplayName() == null ? "" : account.getDisplayName().toLowerCase(Locale.ROOT);
            return !name.isEmpty() && groups.hasPermission(player.getUUID(), "ChestShop.government." + name);
        }
        if (account.getAccountType() == AccountType.BUSINESS) {
            try {
                return shopQueryMapper.countFirmAccess(accountId, player.getUUID()) > 0;
            } catch (RuntimeException ex) {
                return false;
            }
        }
        return false;
    }

    private static BlockPos target(ServerPlayer player) {
        HitResult hit = player.pick(player.blockInteractionRange(), 0f, false);
        return hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b.getBlockPos() : null;
    }
}
