package io.paradaux.treasury.find;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** The 3-row item preview screen; closing it returns to the same results page. */
final class FindPreviewMenu extends FindMenu {

    private final ServerPlayer player;
    private final FindState state;
    private final int resultsPage;
    private final ItemStack preview;
    private final FindController controller;
    private boolean returning;

    FindPreviewMenu(ServerPlayer player, FindState state, int resultsPage, ItemStack preview, FindController controller) {
        super(3, controller.text("find.preview.menu-title"));
        this.player = player;
        this.state = state;
        this.resultsPage = resultsPage;
        this.preview = preview.copy();
        this.controller = controller;
    }

    @Override
    protected void draw() {
        fill(FindIcons.filler());
        set(13, preview.copy());
        set(22, FindButton.of(FindIcons.named(Items.ARROW, controller.menuText("find.button.back")),
                (p, click) -> {
                    returning = true;
                    controller.openResults(p, state, resultsPage);
                }));
    }

    @Override
    protected void onClose(ServerPlayer player) {
        if (!returning) controller.openResults(player, state, resultsPage);
    }
}
