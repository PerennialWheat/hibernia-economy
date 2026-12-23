package io.paradaux.treasury.find;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.function.BiConsumer;

/** One slot in a finder menu: an icon and what happens when it is clicked. */
public record FindButton(ItemStack icon, BiConsumer<ServerPlayer, FindClick> action) {

    public static FindButton display(ItemStack icon) {
        return new FindButton(icon, null);
    }

    public static FindButton of(ItemStack icon, BiConsumer<ServerPlayer, FindClick> action) {
        return new FindButton(icon, action);
    }
}
