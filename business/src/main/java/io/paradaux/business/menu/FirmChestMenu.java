package io.paradaux.business.menu;

import io.paradaux.hibernia.framework.menu.ChestScreen;
import net.minecraft.network.chat.Component;

/** Retain the Business menu API while sharing the locked inventory implementation. */
public final class FirmChestMenu extends ChestScreen {
    public FirmChestMenu(int rows, Component title) {
        super(rows, title);
    }
}
