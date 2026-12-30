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
import io.paradaux.treasury.find.FindController;
import io.paradaux.treasury.find.FindPresentation;
import io.paradaux.treasury.find.FindState;
import io.paradaux.treasury.find.ShorthandItemCodec;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * {@code /find} - search the live shop registry for shops trading an item and open the chest
 * finder (main screen, filters, sorting, results and preview). With no argument it uses the item
 * in the player's main hand; {@code /find <item>} resolves a readable potion/book shorthand, a
 * registry id, a material name, an alias or a stored shop item key.
 */
@Command("find")
@Permission("ChestShop.find")
public final class FindCommand implements CommandHandler {

    private final FindController controller;
    private final ShopQueryApi shopQuery;
    private final ShopToggleService toggles;
    private final ShorthandItemCodec shorthands;

    @Inject
    public FindCommand(FindController controller, ShopQueryApi shopQuery, ShopToggleService toggles,
                       ShorthandItemCodec shorthands) {
        this.controller = controller;
        this.shopQuery = shopQuery;
        this.toggles = toggles;
        this.shorthands = shorthands;
    }

    @Route("")
    @Description("Find shops trading the item in your hand")
    public void held(@Sender ServerPlayer player) {
        controller.cancelPending(player);
        ItemStack item = player.getMainHandItem();
        if (item.isEmpty()) {
            controller.send(player, "find.need-item");
            return;
        }
        ItemStack one = item.copyWithCount(1);
        ElementsItemMapper.Identity id = ElementsItemMapper.identity(one);
        open(player, one, id.itemKey(), displayNameForHeld(one, id));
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
        controller.cancelPending(player);
        Resolved resolved = resolve(code);
        if (resolved == null) {
            controller.prepare(player, () -> stored(code), stored -> {
                if (stored == null) {
                    controller.send(player, "find.unknown-item", "code", code);
                    return;
                }
                ItemStack stack = ItemStack.EMPTY;
                if (stored.row() != null) {
                    try {
                        stack = FindPresentation.decodeItem(stored.row().itemData(), stored.row().material(), player.server);
                    } catch (RuntimeException ignored) {
                        // Fall back to the material prefix.
                    }
                }
                if (stack == null || stack.isEmpty()) stack = stackForKey(stored.key());
                open(player, stack == null ? ItemStack.EMPTY : stack, stored.key(), code);
            });
            return;
        }
        open(player, resolved.stack(), resolved.key(), code);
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
        // A plain potion or single-enchant book can be stored under several item keys; search them all.
        String shorthand = shorthands.encode(stack);
        if (shorthand == null) {
            controller.openMain(player, state);
            return;
        }
        String prefix = ElementsItemMapper.identity(stack).material() + "#";
        controller.prepare(player, () -> equivalentRows(prefix), rows -> {
            state.setEquivalentKeys(equivalentKeys(player, shorthand, rows));
            controller.openMain(player, state);
        });
    }

    private record Resolved(ItemStack stack, String key) {}

    private Resolved resolve(String text) {
        ItemStack shorthand = shorthands.decode(text);
        if (shorthand != null && !shorthand.isEmpty()) {
            return new Resolved(shorthand, ElementsItemMapper.identity(shorthand).itemKey());
        }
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
        return null;
    }

    private record Stored(String key, ShopResult row) {}

    private Stored stored(String text) {
        List<String> keys = shopQuery.matchingItemKeys(text, 10);
        if (keys.isEmpty()) return null;
        String key = keys.stream().filter(k -> k.equalsIgnoreCase(text)).findFirst().orElse(keys.getFirst());
        try {
            List<ShopResult> rows = shopQuery.searchShops(ShopSearchQuery.builder()
                    .itemKey(key)
                    .allMatches(false)
                    .limit(1)
                    .build());
            return new Stored(key, rows.isEmpty() ? null : rows.getFirst());
        } catch (RuntimeException ignored) {
            return new Stored(key, null);
        }
    }

    private List<ShopResult> equivalentRows(String prefix) {
        try {
            return shopQuery.searchShops(ShopSearchQuery.builder()
                    .itemKey(prefix)
                    .fuzzy(true)
                    .allMatches(true)
                    .build());
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private Set<String> equivalentKeys(ServerPlayer player, String shorthand, List<ShopResult> rows) {
        Set<String> keys = new HashSet<>();
        try {
            for (ShopResult row : rows) {
                ItemStack item = FindPresentation.decodeItem(row.itemData(), row.material(), player.server);
                if (!item.isEmpty() && shorthand.equalsIgnoreCase(shorthands.encode(item))) {
                    keys.add(row.itemKey());
                }
            }
        } catch (RuntimeException ignored) {
            // exact key search still works without equivalent keys
        }
        return keys;
    }

    private String displayNameForHeld(ItemStack item, ElementsItemMapper.Identity id) {
        Component custom = item.get(DataComponents.CUSTOM_NAME);
        if (custom != null) {
            String name = custom.getString().trim();
            if (!name.isEmpty()) return name;
        }
        String shorthand = shorthands.encode(item);
        if (shorthand != null && !shorthand.isBlank()) return shorthand;
        return heldLabel(id);
    }

    static String heldLabel(ElementsItemMapper.Identity id) {
        // Keep the serialized component hash in the search key, never in a modded item's title.
        if (id.material().contains(":")) return id.itemName().isBlank() ? id.material() : id.itemName();
        return id.itemKey();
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
