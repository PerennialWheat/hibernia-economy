package io.paradaux.treasury.find;

import io.paradaux.hibernia.framework.menu.ChestLayout;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

/** The 45-result chest layout and item preview for /find. */
final class FindResultsMenu extends FindMenu {

    private static final int PAGE_SIZE = 45;

    private final ServerPlayer player;
    private final FindState state;
    private final FindController controller;
    private int page;

    FindResultsMenu(ServerPlayer player, FindState state, int page, FindController controller) {
        super(6, controller.text("find.results.menu-title"));
        this.player = player;
        this.state = state;
        this.controller = controller;
        this.page = page;
    }

    @Override
    protected void draw() {
        fill(FindIcons.filler());
        List<FoundShop> results = state.results();
        int pages = Math.max(1, (results.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(0, Math.min(page, pages - 1));
        int first = page * PAGE_SIZE;
        int last = Math.min(results.size(), first + PAGE_SIZE);
        for (int i = first; i < last; i++) {
            FoundShop shop = results.get(i);
            ItemStack icon = icon(shop);
            set(resultSlot(i - first, last - first), FindButton.of(icon, (p, click) -> clickShop(p, shop, click)));
        }

        set(45, FindButton.of(FindIcons.named(Items.ARROW, controller.menuText("find.button.back")),
                (p, click) -> controller.openMain(p, state)));

        if (page > 0) {
            set(48, FindButton.of(FindIcons.named(Items.PAPER, controller.menuText("find.button.prev")),
                    (p, click) -> {
                        page--;
                        refresh();
                    }));
        }

        ItemStack summary = state.itemStack() == null || state.itemStack().isEmpty()
                ? new ItemStack(Items.PAPER)
                : state.itemStack().copyWithCount(1);
        FindIcons.addLore(summary, List.of(controller.menuText("find.results.summary",
                "count", results.size(), "page", page + 1, "pages", pages)));
        set(49, summary);

        if ((long) (page + 1) * PAGE_SIZE < results.size()) {
            set(50, FindButton.of(FindIcons.named(Items.PAPER, controller.menuText("find.button.next")),
                    (p, click) -> {
                        page++;
                        refresh();
                    }));
        }
    }

    static int resultSlot(int index, int count) {
        int row = index / 9;
        int firstRow = (5 - (count + 8) / 9) / 2;
        return (firstRow + row) * 9 + ChestLayout.column(index % 9, Math.min(9, count - 9 * row));
    }

    private ItemStack icon(FoundShop shop) {
        FindPresentation presentation = controller.presentation();
        ItemStack icon = presentation.icon(shop);
        if (icon == null) icon = new ItemStack(Items.CHEST);
        icon.set(DataComponents.CUSTOM_NAME, FindIcons.plain(presentation.title(shop)));
        List<Component> lore = new java.util.ArrayList<>();
        for (Component line : presentation.lore(shop)) lore.add(FindIcons.plain(line));
        if (presentation.needsFallback(player, shop, true))
            lore.add(controller.menuText("find.results.location-hint"));
        if (presentation.command(shop, false).isBlank() || presentation.needsFallback(player, shop, false))
            lore.add(controller.menuText("find.results.preview-hint"));
        icon.set(DataComponents.LORE, new ItemLore(lore));
        if (state.fuzzy() && !state.isSearchedItem(shop.itemKey())) {
            icon.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        return icon;
    }

    private void clickShop(ServerPlayer player, FoundShop shop, FindClick click) {
        FindPresentation presentation = controller.presentation();
        boolean left = click.isLeft();
        boolean fallback = presentation.needsFallback(player, shop, left);
        if (left && fallback) {
            close();
            controller.send(player, "find.results.location", "world", shop.world(),
                    "x", shop.x(), "y", shop.y(), "z", shop.z());
            return;
        }
        if (!left && (fallback || presentation.command(shop, false).isBlank())) {
            ItemStack preview = FindPresentation.decodePreview(shop, player.server);
            if (preview.isEmpty()) return;
            controller.openPreview(player, state, page, preview);
            return;
        }
        if (!presentation.command(shop, left).isBlank()) {
            close();
            presentation.navigate(player, shop, left);
        }
    }
}
