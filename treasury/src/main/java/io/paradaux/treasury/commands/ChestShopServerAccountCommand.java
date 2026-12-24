package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.EconomyService;
import com.tac5studios.elementsvault.shop.ShopRegistry;
import com.tac5studios.elementsvault.shop.ShopSource;
import io.paradaux.hibernia.framework.commander.annotations.Arg;
import io.paradaux.hibernia.framework.commander.annotations.Command;
import io.paradaux.hibernia.framework.commander.annotations.Description;
import io.paradaux.hibernia.framework.commander.annotations.GreedyArg;
import io.paradaux.hibernia.framework.commander.annotations.Route;
import io.paradaux.hibernia.framework.commander.annotations.Sender;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.elements.ElementsBridge;
import io.paradaux.treasury.elements.ServerShopAccounts;
import io.paradaux.treasury.elements.ShopMessages;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

/**
 * {@code /chestshop server-account <shop> <account>} - assign a live government account to an
 * Elements server shop (the equivalent of ChestShop's {@code G:<name>} owner on a sign shop), or
 * clear the assignment so the shop returns to the configured server economy / SYSTEM account.
 */
@Command({"chestshop", "cs"})
public final class ChestShopServerAccountCommand implements CommandHandler {

    private final ServerShopAccounts accounts;
    private final ElementsBridge bridge;
    private final Message message;

    @Inject
    public ChestShopServerAccountCommand(ServerShopAccounts accounts, ElementsBridge bridge, Message message) {
        this.accounts = accounts;
        this.bridge = bridge;
        this.message = message;
    }

    @Route("server-account <shop> <account>")
    @Description("Route a server shop's trades through a government account, or clear the assignment")
    public void serverAccount(@Sender ServerPlayer player, @Arg("shop") String shopArg,
                              @GreedyArg(value = "account", sanitize = false) String accountArg) {
        String shopId = ServerShopAccounts.normalizeShopId(shopArg);
        Optional<ShopRegistry> registry = EconomyAPI.get().flatMap(EconomyService::shopRegistry);
        boolean exists = registry.map(r -> r.serverShop(shopId).isPresent()).orElse(false);
        if (!exists) {
            send(player, "shop.server-account.unknown-shop", "shop", shopId);
            return;
        }
        String token = accountArg == null ? "" : accountArg.trim();
        if (token.equalsIgnoreCase("clear") || token.equalsIgnoreCase("none") || token.equals("-")) {
            if (!accounts.canClear(player, shopId)) {
                send(player, "shop.server-account.no-access");
                return;
            }
            accounts.clear(shopId);
            bridge.sync().syncShopById(ShopSource.SERVER, shopId);
            send(player, "shop.server-account.cleared", "shop", shopId);
            return;
        }
        ServerShopAccounts.Resolution resolution = accounts.resolve(token);
        if (!resolution.ok()) {
            String key = switch (resolution.error()) {
                case NOT_GOVERNMENT -> "shop.server-account.not-government";
                case BLOCKED -> "shop.server-account.blocked";
                default -> "shop.server-account.not-found";
            };
            send(player, key, "account", token);
            return;
        }
        if (!accounts.canUse(player, resolution.account())) {
            send(player, "shop.server-account.no-access");
            return;
        }
        accounts.assign(shopId, resolution.account());
        bridge.sync().syncShopById(ShopSource.SERVER, shopId);
        send(player, "shop.server-account.set", "shop", shopId,
                "account", resolution.account().getDisplayName());
    }

    private void send(ServerPlayer player, String key, Object... pairs) {
        player.sendSystemMessage(io.paradaux.hibernia.framework.platform.MinecraftText.toMinecraft(
                message.componentOr(key, ShopMessages.fallback(key),
                        ShopMessages.withPrefix(message, key, pairs))));
    }
}
