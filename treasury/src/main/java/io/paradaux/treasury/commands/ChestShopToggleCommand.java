package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.annotations.Arg;
import io.paradaux.hibernia.framework.commander.annotations.Command;
import io.paradaux.hibernia.framework.commander.annotations.Description;
import io.paradaux.hibernia.framework.commander.annotations.Route;
import io.paradaux.hibernia.framework.commander.annotations.Sender;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.treasury.elements.ShopToggleService;
import net.minecraft.server.level.ServerPlayer;

/** {@code /chestshop toggle visibility|hologram|preview <visible>} for Elements shops. */
@Command({"chestshop", "cs"})
public final class ChestShopToggleCommand implements CommandHandler {

    private final ShopToggleService toggles;

    @Inject
    public ChestShopToggleCommand(ShopToggleService toggles) {
        this.toggles = toggles;
    }

    @Route("toggle visibility <visible>")
    @Description("Show or hide the shop you are looking at in /find")
    public void visibility(@Sender ServerPlayer player, @Arg("visible") boolean visible) {
        toggles.visibility(player, visible);
    }

    @Route("toggle hologram <visible>")
    @Description("Show or hide the floating item preview above the shop you are looking at")
    public void hologram(@Sender ServerPlayer player, @Arg("visible") boolean visible) {
        toggles.hologram(player, visible);
    }

    @Route("toggle preview <visible>")
    @Description("Show or hide shop item previews for yourself")
    public void preview(@Sender ServerPlayer player, @Arg("visible") boolean visible) {
        toggles.preview(player, visible);
    }
}
