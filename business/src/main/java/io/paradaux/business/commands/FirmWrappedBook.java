package io.paradaux.business.commands;

import io.paradaux.business.internal.model.wrapped.WrappedRecap.Screen;
import io.paradaux.hibernia.framework.menu.ReadOnlyBook;
import io.paradaux.treasury.commands.WrappedBook;
import io.paradaux.treasury.internal.model.wrapped.WrappedRecap;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Adapt the shared recap format without passing player text through a message template. */
public final class FirmWrappedBook {
    public static List<Component> pages(List<Screen> screens) {
        return WrappedBook.pages(screens.stream().map(screen -> new WrappedRecap.Screen(
                screen.title(), screen.lines().stream().map(line -> line.stream()
                        .map(run -> new WrappedRecap.Segment(run.text(), WrappedRecap.Style.valueOf(run.style().name())))
                        .toList()).toList())).toList());
    }

    void open(ServerPlayer player, List<Component> pages, List<Screen> screens) {
        if (!pages.isEmpty() && player.containerMenu == player.inventoryMenu) {
            ReadOnlyBook.open(player, "Business Wrapped", "Business", pages);
            return;
        }
        for (var screen : screens) {
            player.sendSystemMessage(Component.literal(screen.title()).withStyle(net.minecraft.ChatFormatting.BOLD));
            for (var segments : screen.lines()) {
                var line = Component.empty();
                for (var segment : segments) line.append(Component.literal(segment.text()));
                player.sendSystemMessage(line);
            }
        }
    }
}
