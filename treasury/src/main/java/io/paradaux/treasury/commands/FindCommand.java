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
import io.paradaux.treasury.elements.ElementsIds;
import io.paradaux.treasury.elements.ElementsItemMapper;
import io.paradaux.treasury.elements.ShopToggleService;
import io.paradaux.treasury.find.FindController;
import io.paradaux.treasury.find.FindState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Locale;

/**
 * {@code /find} - search the live shop registry for shops trading an item and open the chest
 * finder (main screen, filters, sorting, results and preview). With no argument it uses the item
 * in the player's main hand; {@code /find <item>} resolves a registry id, a material name, an
 * alias or a stored shop item key.
 */
@Command("find")
@Permission("ChestShop.find")
public final class FindCommand implements CommandHandler {

    private final FindController controller;
    private final ShopQueryApi shopQuery;
    private final ShopToggleService toggles;

    @Inject
    public FindCommand(FindController controller, ShopQueryApi shopQuery, ShopToggleService toggles) {
        this.controller = controller;
        this.shopQuery = shopQuery;
        this.toggles = toggles;
    }

    @Route("")
    @Description("Find shops trading the item in your hand")
    public void held(@Sender ServerPlayer player) {
        ItemStack item = player.getMainHandItem();
        if (item.isEmpty()) {
            controller.send(player, "find.need-item", "item", "<item>");
            return;
        }
        ElementsItemMapper.Identity id = ElementsItemMapper.identity(item);
        open(player, item.copyWithCount(1), id.itemKey(), item.getHoverName().getString());
    }

    @Route("<item>")
    @Description("Find shops trading an item")
    public void typed(@Sender ServerPlayer player, @GreedyArg(value = "item", sanitize = false) String term) {
        String text = term == null ? "" : term.trim();
        if (text.isEmpty()) {
            held(player);
            return;
        }
        String code = controller.aliases().normalize(text);
        Resolved resolved = resolve(code);
        if (resolved == null) {
            controller.send(player, "find.unknown-item", "code", code);
            return;
        }
        String display = resolved.stack().isEmpty() ? code : resolved.stack().getHoverName().getString();
        open(player, resolved.stack(), resolved.key(), display);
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

    private void open(ServerPlayer player, ItemStack stack, String key, String display) {
        controller.presentation().reload();
        controller.aliases().reload();
        FindState state = new FindState(
                stack,
                key,
                display,
                ElementsIds.worldName(player.level().dimension()),
                ElementsIds.worldUuid(player.level().dimension()),
                player.blockPosition().getX(),
                player.blockPosition().getY(),
                player.blockPosition().getZ(),
                true);
        controller.openMain(player, state);
    }

    private record Resolved(ItemStack stack, String key) {}

    private Resolved resolve(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        ItemStack direct = stackForId(lower);
        if (direct == null && !lower.contains(":")) {
            direct = stackForId("minecraft:" + lower.replace(' ', '_'));
        }
        if (direct != null) {
            return new Resolved(direct, ElementsItemMapper.identity(direct).itemKey());
        }
        for (Item item : BuiltInRegistries.ITEM) {
            ItemStack candidate = new ItemStack(item);
            if (!candidate.isEmpty() && candidate.getHoverName().getString().equalsIgnoreCase(text)) {
                return new Resolved(candidate, ElementsItemMapper.identity(candidate).itemKey());
            }
        }
        List<String> keys = shopQuery.matchingItemKeys(text, 10);
        if (!keys.isEmpty()) {
            String key = keys.get(0);
            ItemStack stack = stackForKey(key);
            return new Resolved(stack == null ? ItemStack.EMPTY : stack, key);
        }
        return null;
    }

    private static ItemStack stackForId(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) return null;
        Item item = BuiltInRegistries.ITEM.get(rl);
        return item == null ? null : new ItemStack(item);
    }

    private static ItemStack stackForKey(String key) {
        String material = key;
        int hash = material.indexOf('#');
        if (hash >= 0) material = material.substring(0, hash);
        String lower = material.toLowerCase(Locale.ROOT);
        ItemStack stack = stackForId(lower);
        if (stack == null) stack = stackForId("minecraft:" + lower);
        return stack;
    }
}
