package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.EconomyService;
import com.tac5studios.elementsvault.shop.ShopInfo;
import com.tac5studios.elementsvault.shop.ShopRegistry;
import io.paradaux.hibernia.framework.commander.annotations.Arg;
import io.paradaux.hibernia.framework.commander.annotations.Command;
import io.paradaux.hibernia.framework.commander.annotations.Description;
import io.paradaux.hibernia.framework.commander.annotations.GreedyArg;
import io.paradaux.hibernia.framework.commander.annotations.Route;
import io.paradaux.hibernia.framework.commander.annotations.Permission;
import io.paradaux.hibernia.framework.commander.annotations.Sender;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.elements.ElementsBridge;
import io.paradaux.treasury.elements.ServerShopAccounts;
import io.paradaux.treasury.elements.ShopMessages;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

/**
 * {@code /chestshop server-account <shop> <account>} (alias {@code /cs}, and {@code /shop
 * server-account}) - assign a live government account to an Elements server shop or admin
 * container shop (the equivalent of ChestShop's {@code G:<name>} owner on a sign shop), or clear
 * the assignment so the shop returns to the configured server economy / SYSTEM account.
 */
@Command({"chestshop", "cs", "shop"})
public final class ChestShopServerAccountCommand implements CommandHandler {

    private final ElementsBridge bridge;
    private final Message message;

    @Inject
    public ChestShopServerAccountCommand(ElementsBridge bridge, Message message) {
        this.bridge = bridge;
        this.message = message;
    }

    @Permission("treasury.admin.deliveries")
    @Route("deliveries status")
    public void marketStatus(@Sender ServerPlayer player) {
        bridge.marketStatus(player);
    }

    @Permission("treasury.admin.deliveries")
    @Route("deliveries")
    public void deliveries(@Sender ServerPlayer player) {
        bridge.reviewDelivery(player, "1", null, null);
    }

    @Permission("treasury.admin.deliveries")
    @Route("deliveries list <page>")
    public void listDeliveries(@Sender ServerPlayer player, @Arg("page") String page) {
        bridge.reviewDelivery(player, page, null, null);
    }

    @Permission("treasury.admin.deliveries")
    @Route("deliveries inspect <trade>")
    public void inspectDelivery(@Sender ServerPlayer player, @Arg("trade") String trade) {
        bridge.reviewDelivery(player, null, trade, null);
    }

    @Permission("treasury.admin.deliveries")
    @Route("deliveries resolve <trade> <state> reconciled")
    public void resolveDelivery(@Sender ServerPlayer player, @Arg("trade") String trade, @Arg("state") String state) {
        bridge.reviewDelivery(player, null, trade, state);
    }

    @Route("server-account <shop> <account>")
    @Description("Route a server shop's trades through a government account, or clear the assignment")
    public void serverAccount(@Sender ServerPlayer player, @Arg("shop") String shopArg,
                              @GreedyArg(value = "account", sanitize = false) String accountArg) {
        Optional<ShopRegistry> registry = EconomyAPI.get().flatMap(EconomyService::shopRegistry);
        String shopId = registry.map(r -> resolveServerShopId(r, shopArg)).orElse(null);
        if (shopId == null) {
            send(player, "shop.server-account.unknown-shop", "shop", ServerShopAccounts.normalizeShopId(shopArg));
            return;
        }
        String token = accountArg == null ? "" : accountArg.trim();
        boolean clear = token.equalsIgnoreCase("clear") || token.equalsIgnoreCase("none") || token.equals("-");
        bridge.changeRoute(player, shopId, clear ? null : token, (result, name) -> {
            switch (result) {
                case SET -> send(player, "shop.server-account.set", "shop", shopId, "account", name);
                case CLEARED -> send(player, "shop.server-account.cleared", "shop", shopId);
                case DENIED -> send(player, "shop.server-account.no-access");
                case FAILED -> send(player, "shop.server-account.failed");
                case NOT_FOUND -> send(player, "shop.server-account.not-found", "account", token);
                case NOT_GOVERNMENT -> send(player, "shop.server-account.not-government", "account", token);
                case BLOCKED -> send(player, "shop.server-account.blocked", "account", token);
            }
        });
    }

    /**
     * Resolve a server shop by its normalised id or by its display name. Container-backed admin
     * shops keep a random Elements shop id, so staff can name them instead of typing that id.
     */
    private static String resolveServerShopId(ShopRegistry registry, String shopArg) {
        if (registry == null || shopArg == null || shopArg.isBlank()) return null;
        String normalized = ServerShopAccounts.normalizeShopId(shopArg);
        if (!normalized.isEmpty() && registry.serverShop(normalized).isPresent()) return normalized;
        String wanted = shopArg.trim();
        String normalizedName = ServerShopAccounts.normalizeShopId(wanted);
        String match = null;
        for (ShopInfo info : registry.serverShops()) {
            if (info.id().equalsIgnoreCase(wanted)) return info.id();
            if (!info.name().equalsIgnoreCase(wanted)
                    && !ServerShopAccounts.normalizeShopId(info.name()).equals(normalizedName)) continue;
            if (match != null) return null; // ambiguous name: ask for the id instead
            match = info.id();
        }
        return match;
    }

    private void send(ServerPlayer player, String key, Object... pairs) {
        player.sendSystemMessage(io.paradaux.hibernia.framework.platform.MinecraftText.toMinecraft(
                message.componentOr(key, ShopMessages.fallback(key),
                        ShopMessages.withPrefix(message, key, pairs))));
    }
}
