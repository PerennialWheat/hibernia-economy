package io.paradaux.treasury.find;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/** The /find main screen: searched item preview, quick actions, fuzzy toggle, filters/sort and search. */
final class FindMainMenu extends FindMenu {

    private final ServerPlayer player;
    private final FindState state;
    private final FindController controller;

    FindMainMenu(ServerPlayer player, FindState state, FindController controller) {
        super(3, controller.text("find.title", "item", state.itemDisplayName()));
        this.player = player;
        this.state = state;
        this.controller = controller;
    }

    @Override
    protected void draw() {
        ItemStack filler = FindIcons.filler();
        fill(filler);
        ItemStack preview = state.itemStack();
        if (preview != null && !preview.isEmpty()) {
            set(4, preview.copyWithCount(1));
        }

        // Row 1: five actions centered on columns 2-6.
        set(11, FindButton.of(FindIcons.named(Items.GOLD_INGOT, controller.menuText("find.button.buy-cheap")),
                (p, click) -> {
                    state.presetBuyCheap();
                    controller.search(p, state);
                }));
        set(12, FindButton.of(FindIcons.named(Items.COMPASS, controller.menuText("find.button.buy-nearby")),
                (p, click) -> {
                    state.presetBuyNearby();
                    controller.search(p, state);
                }));
        set(13, FindButton.of(FindIcons.named(Items.EMERALD, controller.menuText("find.button.sell-best")),
                (p, click) -> {
                    state.presetSellBest();
                    controller.search(p, state);
                }));
        set(14, FindButton.of(FindIcons.named(Items.HOPPER, controller.menuText("find.button.filters")),
                (p, click) -> controller.openFilters(p, state)));
        set(15, FindButton.of(FindIcons.named(Items.COMPARATOR, controller.menuText("find.button.sorting")),
                (p, click) -> controller.openSort(p, state)));

        // Row 2: fuzzy, search and close symmetric around the center column.
        boolean fuzzy = state.fuzzy();
        set(20, FindButton.of(FindIcons.named(fuzzy ? Items.LIME_DYE : Items.GRAY_DYE,
                controller.menuText("find.toggle.fuzzy"),
                List.of(controller.menuText(fuzzy ? "find.opt.on" : "find.opt.off"))), (p, click) -> {
            state.setFuzzy(!state.fuzzy());
            refresh();
        }));
        set(22, FindButton.of(FindIcons.named(Items.LIME_CONCRETE, controller.menuText("find.button.search")),
                (p, click) -> controller.search(p, state)));
        set(24, FindButton.of(FindIcons.named(Items.BARRIER, controller.menuText("find.button.close")),
                (p, click) -> close()));
    }
}
