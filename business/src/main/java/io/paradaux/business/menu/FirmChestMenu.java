package io.paradaux.business.menu;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Server-side chest menu used by the Business /firm menu screens. The client sees a
 * plain vanilla chest; every top-row click is handled server-side and inventory
 * transfers are blocked.
 */
public final class FirmChestMenu {

    private final int rows;
    private final Component title;
    private final Map<Integer, Button> buttons = new HashMap<>();
    private ServerPlayer viewer;
    private Gui gui;

    public FirmChestMenu(int rows, Component title) {
        this.rows = Math.max(1, Math.min(6, rows));
        this.title = title;
    }

    public static ItemStack named(Item item, Component name, List<Component> lore) {
        return named(new ItemStack(item), name, lore);
    }

    public static ItemStack named(Item item, Component name) {
        return named(item, name, List.of());
    }

    public static ItemStack named(ItemStack stack, Component name, List<Component> lore) {
        stack.set(DataComponents.CUSTOM_NAME, plain(name));
        if (!lore.isEmpty()) {
            List<Component> lines = new ArrayList<>();
            for (Component c : lore) lines.add(plain(c));
            stack.set(DataComponents.LORE, new ItemLore(lines));
        }
        stack.set(DataComponents.HIDE_ADDITIONAL_TOOLTIP, Unit.INSTANCE);
        return stack;
    }

    public static ItemStack filler() {
        ItemStack stack = new ItemStack(Items.GRAY_STAINED_GLASS_PANE);
        stack.set(DataComponents.HIDE_TOOLTIP, Unit.INSTANCE);
        return stack;
    }

    public static MutableComponent plain(Component c) {
        return c.copy().withStyle(style -> style.withItalic(false));
    }

    public void fill() {
        for (int i = 0; i < rows * 9; i++) {
            if (!buttons.containsKey(i)) {
                set(i, filler(), null);
            }
        }
    }

    public void set(int slot, ItemStack icon, Consumer<ServerPlayer> action) {
        if (slot < 0 || slot >= rows * 9) return;
        buttons.put(slot, new Button(icon, action));
        if (gui != null) gui.show(slot, icon == null ? ItemStack.EMPTY : icon.copy());
    }

    public void open(ServerPlayer player) {
        if (player.hasDisconnected()) return;
        player.server.tell(new TickTask(player.server.getTickCount(), () -> openNow(player)));
    }

    private void openNow(ServerPlayer player) {
        if (player.hasDisconnected()) return;
        this.viewer = player;
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> {
            gui = new Gui(id, inv, this);
            for (int i = 0; i < rows * 9; i++) {
                Button button = buttons.get(i);
                gui.show(i, button == null || button.icon() == null ? ItemStack.EMPTY : button.icon().copy());
            }
            return gui;
        }, title));
    }

    public void close() {
        if (viewer != null && gui != null && viewer.containerMenu == gui) {
            viewer.closeContainer();
        }
    }

    private void handleClick(ServerPlayer player, int slot) {
        Button button = buttons.get(slot);
        if (button == null || button.action() == null) return;
        button.action().accept(player);
    }

    private record Button(ItemStack icon, Consumer<ServerPlayer> action) {}

    private static final class Gui extends AbstractContainerMenu {
        private final FirmChestMenu menu;
        private final SimpleContainer top;
        private final int topSize;

        Gui(int id, Inventory inv, FirmChestMenu menu) {
            super(type(menu.rows), id);
            this.menu = menu;
            this.topSize = menu.rows * 9;
            this.top = new SimpleContainer(topSize);
            for (int i = 0; i < topSize; i++) addSlot(new LockedSlot(top, i));
            int offset = (menu.rows - 4) * 18;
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
                boolean activates = type == ClickType.PICKUP || type == ClickType.QUICK_MOVE || type == ClickType.CLONE;
                if (activates && player instanceof ServerPlayer sp) {
                    menu.handleClick(sp, slotId);
                }
                resync();
                return;
            }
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
            return true;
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
            if (player instanceof ServerPlayer sp && menu.gui == this) {
                menu.gui = null;
            }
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
}
