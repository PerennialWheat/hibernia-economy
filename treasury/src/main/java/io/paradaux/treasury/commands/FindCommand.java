package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.annotations.Arg;
import io.paradaux.hibernia.framework.commander.annotations.Command;
import io.paradaux.hibernia.framework.commander.annotations.Description;
import io.paradaux.hibernia.framework.commander.annotations.GreedyArg;
import io.paradaux.hibernia.framework.commander.annotations.Permission;
import io.paradaux.hibernia.framework.commander.annotations.Route;
import io.paradaux.hibernia.framework.commander.annotations.Sender;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.treasury.api.ShopQueryApi;
import io.paradaux.treasury.api.market.ShopResult;
import io.paradaux.treasury.api.market.ShopSearchQuery;
import io.paradaux.treasury.elements.ElementsIds;
import io.paradaux.treasury.elements.ElementsItemMapper;
import io.paradaux.treasury.elements.ShopToggleService;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;

/**
 * {@code /find} - search the live shop registry for shops trading an item. NeoForge port:
 * results are sent as chat lines (no dialog API on 1.21.1).
 */
@Command("find")
@Permission("ChestShop.find")
public final class FindCommand implements CommandHandler {

    private final ShopQueryApi shopQuery;
    private final ShopToggleService toggles;

    @Inject
    public FindCommand(ShopQueryApi shopQuery, ShopToggleService toggles) {
        this.shopQuery = shopQuery;
        this.toggles = toggles;
    }

    @Route("")
    @Description("Find shops trading the item in your hand")
    public void held(@Sender ServerPlayer player) {
        ItemStack item = player.getMainHandItem();
        if (item.isEmpty()) {
            player.sendSystemMessage(Component.literal("Hold an item or use /find <item>."));
            return;
        }
        ElementsItemMapper.Identity id = ElementsItemMapper.identity(item);
        search(player, id.itemKey(), false, id.itemName());
    }

    @Route("<item>")
    @Description("Find shops trading an item")
    public void byName(@Sender ServerPlayer player, @GreedyArg(value = "item", sanitize = false) String term) {
        String text = term == null ? "" : term.trim();
        if (text.isEmpty()) {
            held(player);
            return;
        }
        ResourceLocation rl = ResourceLocation.tryParse(text.toLowerCase());
        if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)) {
            ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(rl));
            ElementsItemMapper.Identity id = ElementsItemMapper.identity(stack);
            search(player, id.itemKey(), false, id.itemName());
            return;
        }
        List<String> keys = shopQuery.matchingItemKeys(text, 10);
        if (!keys.isEmpty()) {
            search(player, keys.get(0), false, text);
        } else {
            search(player, text, true, text);
        }
    }

    @Route("toggle visibility <visible>")
    @Description("Show or hide the shop you are looking at in /find")
    public void toggleVisibility(@Sender ServerPlayer player, @Arg("visible") boolean visible) {
        toggles.visibility(player, visible);
    }

    @Route("toggle hologram <visible>")
    @Description("Show or hide the floating item preview above the shop you are looking at")
    public void toggleHologram(@Sender ServerPlayer player, @Arg("visible") boolean visible) {
        toggles.hologram(player, visible);
    }

    @Route("toggle preview <visible>")
    @Description("Show or hide shop item previews for yourself")
    public void togglePreview(@Sender ServerPlayer player, @Arg("visible") boolean visible) {
        toggles.preview(player, visible);
    }

    private void search(ServerPlayer player, String key, boolean fuzzy, String display) {
        String world = ElementsIds.worldName(player.level().dimension());
        List<ShopResult> rows;
        try {
            rows = shopQuery.searchShops(ShopSearchQuery.builder()
                    .itemKey(key)
                    .fuzzy(fuzzy)
                    .world(world)
                    .allMatches(true)
                    .build());
        } catch (RuntimeException ex) {
            player.sendSystemMessage(Component.literal("Shop search failed."));
            return;
        }
        if (rows.isEmpty()) {
            player.sendSystemMessage(Component.literal("No shops found for " + display + "."));
            return;
        }
        int qx = player.blockPosition().getX(), qy = player.blockPosition().getY(), qz = player.blockPosition().getZ();
        List<ShopResult> sorted = rows.stream()
                .sorted(Comparator.comparingLong((ShopResult r) -> dist(r, qx, qy, qz))
                        .thenComparing(r -> r.buyPrice() == null ? BigDecimal.valueOf(Long.MAX_VALUE) : r.buyPrice()))
                .limit(15)
                .toList();
        player.sendSystemMessage(Component.literal("Shops for " + display + " (" + rows.size() + "):").withStyle(ChatFormatting.AQUA));
        for (ShopResult r : sorted) {
            String owner = r.adminShop() ? "Admin Shop" : (r.ownerName() == null ? "?" : r.ownerName());
            String buy = r.buyPrice() == null ? "-" : money(r.buyPrice(), r.batchQty());
            String sell = r.sellPrice() == null ? "-" : money(r.sellPrice(), r.batchQty());
            String stock = r.adminShop() ? "unlimited" : (r.currentStock() == null ? "?" : Integer.toString(r.currentStock()));
            String space = r.adminShop() ? "unlimited" : (r.estimatedCapacity() == null ? "?" : Integer.toString(r.estimatedCapacity()));
            String line = String.format("%s | buy %s / sell %s | stock %s space %s | %s %d, %d, %d",
                    owner, buy, sell, stock, space, r.world(), r.signX(), r.signY(), r.signZ());
            player.sendSystemMessage(Component.literal(line));
        }
    }

    private static long dist(ShopResult r, int x, int y, int z) {
        long dx = r.signX() - x, dy = r.signY() - y, dz = r.signZ() - z;
        return dx * dx + dy * dy + dz * dz;
    }

    private static String money(BigDecimal price, int batch) {
        BigDecimal unit = price.divide(BigDecimal.valueOf(Math.max(1, batch)), 2, RoundingMode.HALF_UP);
        return "$" + unit.toPlainString();
    }
}
