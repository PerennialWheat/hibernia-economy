package io.paradaux.treasury.find;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/** The /find filters screen. Toggles edit a draft; Save applies it, Back discards it. */
final class FindFiltersMenu extends FindMenu {

    private final ServerPlayer player;
    private final FindState state;
    private final FindController controller;
    private boolean buy;
    private boolean sell;
    private boolean both;
    private boolean showEmpty;
    private boolean showFull;

    FindFiltersMenu(ServerPlayer player, FindState state, FindController controller) {
        super(3, controller.text("find.filters.title"));
        this.player = player;
        this.state = state;
        this.controller = controller;
        this.buy = state.shopTypes().contains(FindType.BUY);
        this.sell = state.shopTypes().contains(FindType.SELL);
        this.both = state.shopTypes().contains(FindType.BOTH);
        this.showEmpty = !state.hideEmpty();
        this.showFull = !state.hideFull();
    }

    @Override
    protected void draw() {
        fill(FindIcons.filler());
        // Five toggles centered on columns 2-6.
        toggle(11, "find.filter.buy", buy, () -> buy = !buy);
        toggle(12, "find.filter.sell", sell, () -> sell = !sell);
        toggle(13, "find.filter.both", both, () -> both = !both);
        toggle(14, "find.filter.show-empty", showEmpty, () -> showEmpty = !showEmpty);
        toggle(15, "find.filter.show-full", showFull, () -> showFull = !showFull);

        set(22, FindButton.of(FindIcons.named(Items.LIME_CONCRETE, controller.menuText("find.button.save")),
                (p, click) -> {
                    List<FindType> types = new ArrayList<>();
                    if (buy) types.add(FindType.BUY);
                    if (sell) types.add(FindType.SELL);
                    if (both) types.add(FindType.BOTH);
                    state.setShopTypes(types);
                    state.setHideEmpty(!showEmpty);
                    state.setHideFull(!showFull);
                    controller.openMain(p, state);
                }));
        set(26, FindButton.of(FindIcons.named(Items.ARROW, controller.menuText("find.button.back")),
                (p, click) -> controller.openMain(p, state)));
    }

    private void toggle(int slot, String labelKey, boolean on, Runnable flip) {
        set(slot, FindButton.of(FindIcons.named(on ? Items.LIME_DYE : Items.GRAY_DYE,
                controller.menuText(labelKey),
                List.of(controller.menuText(on ? "find.opt.on" : "find.opt.off"))), (p, click) -> {
            flip.run();
            refresh();
        }));
    }
}
