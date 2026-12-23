package io.paradaux.treasury.find;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Unit;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/** Builds the vanilla items finder menus are made of. Names and lore are never italic. */
final class FindIcons {

    private FindIcons() {}

    static ItemStack named(Item item, Component name, List<Component> lore) {
        return named(new ItemStack(item), name, lore);
    }

    static ItemStack named(Item item, Component name) {
        return named(item, name, List.of());
    }

    static ItemStack named(ItemStack stack, Component name, List<Component> lore) {
        stack.set(DataComponents.CUSTOM_NAME, plain(name));
        if (!lore.isEmpty()) {
            List<Component> lines = new ArrayList<>();
            for (Component c : lore) lines.add(plain(c));
            stack.set(DataComponents.LORE, new ItemLore(lines));
        }
        stack.set(DataComponents.HIDE_ADDITIONAL_TOOLTIP, Unit.INSTANCE);
        return stack;
    }

    static ItemStack addLore(ItemStack stack, List<Component> lore) {
        ItemLore old = stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
        List<Component> lines = new ArrayList<>(old.lines());
        for (Component c : lore) lines.add(plain(c));
        stack.set(DataComponents.LORE, new ItemLore(lines));
        return stack;
    }

    static ItemStack filler() {
        ItemStack stack = new ItemStack(Items.GRAY_STAINED_GLASS_PANE);
        stack.set(DataComponents.HIDE_TOOLTIP, Unit.INSTANCE);
        return stack;
    }

    static MutableComponent plain(Component c) {
        return c.copy().withStyle(style -> style.withItalic(false));
    }
}
