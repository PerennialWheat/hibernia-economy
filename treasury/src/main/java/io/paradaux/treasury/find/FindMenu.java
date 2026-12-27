package io.paradaux.treasury.find;

import net.minecraft.network.chat.Component;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/** A server-side chest menu for the /find screens. */
abstract class FindMenu {

    private final int rows;
    private final Component title;
    private final Map<Integer, FindButton> buttons = new HashMap<>();
    protected ServerPlayer viewer;
    private FindChestGui gui;

    protected FindMenu(int rows, Component title) {
        this.rows = Math.max(1, Math.min(6, rows));
        // Vanilla inventory backgrounds are light. Chat palette colors wash out here.
        this.title = Component.literal(title.getString());
    }

    public int rows() {
        return rows;
    }

    public int size() {
        return rows * 9;
    }

    protected abstract void draw();

    protected boolean stillValid(Player player) {
        return true;
    }

    protected void onClose(ServerPlayer player) {}

    protected void set(int slot, FindButton button) {
        if (slot < 0 || slot >= size()) return;
        buttons.put(slot, button);
        if (gui != null) gui.show(slot, button == null ? ItemStack.EMPTY : button.icon().copy());
    }

    protected void set(int slot, ItemStack display) {
        set(slot, FindButton.display(display));
    }

    protected void set(int row, int col, FindButton button) {
        set(row * 9 + col, button);
    }

    protected void set(int row, int col, ItemStack display) {
        set(row * 9 + col, FindButton.display(display));
    }

    protected void fill(ItemStack filler) {
        for (int i = 0; i < size(); i++) {
            if (!buttons.containsKey(i)) set(i, FindButton.display(filler.copy()));
        }
    }

    protected void fillRow(int row, ItemStack filler) {
        for (int col = 0; col < 9; col++) {
            int slot = row * 9 + col;
            if (!buttons.containsKey(slot)) set(slot, FindButton.display(filler.copy()));
        }
    }

    protected void clear() {
        buttons.clear();
        if (gui != null) {
            for (int i = 0; i < size(); i++) gui.show(i, ItemStack.EMPTY);
        }
    }

    void open(ServerPlayer player) {
        if (player.hasDisconnected()) return;
        player.server.tell(new TickTask(player.server.getTickCount(), () -> openNow(player)));
    }

    private void openNow(ServerPlayer player) {
        if (player.hasDisconnected()) return;
        this.viewer = player;
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> {
            gui = new FindChestGui(id, inv, this);
            redraw();
            return gui;
        }, title));
    }

    void refresh() {
        if (gui == null) return;
        redraw();
        gui.broadcastChanges();
    }

    private void redraw() {
        clear();
        draw();
    }

    void close() {
        if (viewer != null && gui != null && viewer.containerMenu == gui) viewer.closeContainer();
    }

    void closed(ServerPlayer player, FindChestGui which) {
        if (which != gui) return;
        gui = null;
        onClose(player);
    }

    void handleClick(ServerPlayer player, int slot, FindClick click) {
        FindButton button = buttons.get(slot);
        if (button == null || button.action() == null) return;
        button.action().accept(player, click);
    }
}
