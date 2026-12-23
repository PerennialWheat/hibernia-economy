package io.paradaux.treasury.find;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The server side of a finder chest menu. The client sees a plain vanilla chest (GENERIC_9xN),
 * so no client mod is needed. Every top-row click goes to the menu; nothing can be taken or put.
 */
final class FindChestGui extends AbstractContainerMenu {

    private final FindMenu menu;
    private final SimpleContainer top;
    private final int topSize;

    FindChestGui(int id, Inventory inv, FindMenu menu) {
        super(type(menu.rows()), id);
        this.menu = menu;
        this.topSize = menu.rows() * 9;
        this.top = new SimpleContainer(topSize);
        for (int i = 0; i < topSize; i++) addSlot(new LockedSlot(top, i));
        int offset = (menu.rows() - 4) * 18;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(inv, col + row * 9 + 9, 8 + col * 18, 103 + row * 18 + offset));
            }
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(inv, col, 8 + col * 18, 161 + offset));
    }

    static MenuType<?> type(int rows) {
        return switch (rows) {
            case 1 -> MenuType.GENERIC_9x1;
            case 2 -> MenuType.GENERIC_9x2;
            case 3 -> MenuType.GENERIC_9x3;
            case 4 -> MenuType.GENERIC_9x4;
            case 5 -> MenuType.GENERIC_9x5;
            default -> MenuType.GENERIC_9x6;
        };
    }

    void show(int slot, ItemStack stack) {
        top.setItem(slot, stack);
    }

    @Override
    public void clicked(int slotId, int button, ClickType type, Player player) {
        if (slotId >= 0 && slotId < topSize) {
            // Only real clicks activate buttons; number-key swaps, drops, drags and double-clicks do not.
            boolean activates = type == ClickType.PICKUP || type == ClickType.QUICK_MOVE || type == ClickType.CLONE;
            if (activates && player instanceof ServerPlayer sp) {
                menu.handleClick(sp, slotId, FindClick.of(type, button));
            }
            resync();
            return;
        }
        // Finder screens are read-only: cancel inventory clicks too so items never move.
        resync();
    }

    private void resync() {
        sendAllDataToRemote();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return menu.stillValid(player);
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return false;
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return false;
    }

    @Override
    public void removed(Player player) {
        top.clearContent();
        super.removed(player);
        if (player instanceof ServerPlayer sp) menu.closed(sp, this);
    }

    private static final class LockedSlot extends Slot {
        LockedSlot(Container c, int i) {
            super(c, i, 0, 0);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return false;
        }

        @Override
        public boolean mayPickup(Player player) {
            return false;
        }
    }
}
