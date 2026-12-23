package io.paradaux.treasury.elements;

import com.google.inject.Inject;
import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.EconomyService;
import com.tac5studios.elementsvault.shop.ShopInfo;
import com.tac5studios.elementsvault.shop.ShopRegistry;
import com.tac5studios.elementsvault.shop.ShopSettings;
import io.paradaux.treasury.api.MarketApi;
import io.paradaux.treasury.services.GroupResolver;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Optional;

/** Implements /chestshop toggle and /find toggle against Elements shops. */
public final class ShopToggleService {

    private final ElementsBridge bridge;
    private final MarketApi market;
    private final GroupResolver groups;

    @Inject
    public ShopToggleService(ElementsBridge bridge, MarketApi market, GroupResolver groups) {
        this.bridge = bridge;
        this.market = market;
        this.groups = groups;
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
            player.sendSystemMessage(Component.literal("Look at a shop container."));
            return;
        }
        Optional<ShopRegistry> registry = EconomyAPI.get().flatMap(EconomyService::shopRegistry);
        ShopInfo shop = registry.flatMap(r -> r.at(player.level().dimension(), pos)).orElse(null);
        if (shop == null) {
            player.sendSystemMessage(Component.literal("Look at a shop container."));
            return;
        }
        boolean admin = player.hasPermissions(2)
                || groups.hasPermission(player.getUUID(), "ChestShop.admin")
                || groups.hasPermission(player.getUUID(), "economy.shop.others");
        boolean owner = shop.owner() != null && shop.owner().equals(player.getUUID());
        if (!owner && !admin) {
            player.sendSystemMessage(Component.literal("You do not own this shop."));
            return;
        }
        Optional<ShopSettings> settings = EconomyAPI.get().flatMap(EconomyService::shopSettings);
        if (settings.isEmpty()) {
            player.sendSystemMessage(Component.literal("Shop settings are turned off."));
            return;
        }
        boolean changed = visibility ? settings.get().setVisible(shop.source(), shop.id(), value)
                : settings.get().setHologram(shop.source(), shop.id(), value);
        if (!changed) {
            player.sendSystemMessage(Component.literal("Shop not found."));
            return;
        }
        bridge.sync().syncShopById(shop.source(), shop.id());
        String label = visibility ? "Shop visibility" : "Shop hologram";
        player.sendSystemMessage(Component.literal(label + ": " + (value ? "shown" : "hidden")));
    }

    public void preview(ServerPlayer player, boolean visible) {
        Optional<ShopSettings> settings = EconomyAPI.get().flatMap(EconomyService::shopSettings);
        if (settings.isEmpty()) {
            player.sendSystemMessage(Component.literal("Shop settings are turned off."));
            return;
        }
        settings.get().setPreviewEnabled(player.getUUID(), visible);
        market.setPreviewPreference(player.getUUID(), visible);
        player.sendSystemMessage(Component.literal("Shop previews: " + (visible ? "shown" : "hidden")));
    }

    private static BlockPos target(ServerPlayer player) {
        HitResult hit = player.pick(player.blockInteractionRange(), 0f, false);
        return hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b.getBlockPos() : null;
    }
}
