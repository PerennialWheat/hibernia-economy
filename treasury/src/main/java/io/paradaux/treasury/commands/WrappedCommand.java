package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import static io.paradaux.hibernia.framework.platform.MinecraftText.toMinecraft;
import io.paradaux.hibernia.framework.commander.annotations.Arg;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.internal.model.wrapped.WrappedRecap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import io.paradaux.hibernia.framework.commander.annotations.Async;
import io.paradaux.hibernia.framework.commander.annotations.Command;
import io.paradaux.hibernia.framework.commander.annotations.Description;
import io.paradaux.hibernia.framework.commander.annotations.Permission;
import io.paradaux.hibernia.framework.commander.annotations.Route;
import io.paradaux.hibernia.framework.commander.annotations.Sender;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.internal.model.wrapped.WrappedEdition;
import io.paradaux.treasury.services.WrappedService;
import java.util.Optional;

/**
 * {@code /treasury wrapped}: the year-end recap (PAR-654). A separate handler on the shared
 * {@code treasury} root, which the command manager merges with {@link TreasuryCommand}. The
 * class-level permission is the route's permission, and keeps the root visible to everyone who
 * can run it.
 */
@Command({"treasury", "tr"})
@Permission("treasury.command.wrapped")
public class WrappedCommand implements CommandHandler {

    private final HiberniaScheduler scheduler;
    private final Message message;
    private final FeatureFlagApi flags;
    private final WrappedService wrapped;

    @Inject
    public WrappedCommand(
            HiberniaScheduler scheduler, Message message, FeatureFlagApi flags, WrappedService wrapped) {
        this.scheduler = scheduler;
        this.message = message;
        this.flags = flags;
        this.wrapped = wrapped;
    }

    @Route("wrapped")
    @Async
    @Description("Open your year-end Wrapped recap")
    public void wrapped(@Sender ServerPlayer player) {
        show(player.getUUID(), 1, true);
    }

    @Route("wrapped <page>")
    @Async
    public void page(@Sender ServerPlayer player, @Arg("page") int page) {
        show(player.getUUID(), page);
    }

    void show(java.util.UUID uuid, int page) {
        show(uuid, page, false);
    }

    private void show(java.util.UUID uuid, int page, boolean book) {
        if (!flags.isEnabled(WrappedService.FLAG)) {
            message.send(uuid, "treasury.wrapped.disabled");
            return;
        }
        Optional<WrappedEdition> edition = wrapped.open(uuid);
        if (edition.isEmpty()) {
            message.send(uuid, "treasury.wrapped.none");
            return;
        }
        var screens = edition.get().recap().screens();
        if (screens.isEmpty()) {
            message.send(uuid, "treasury.wrapped.none");
            return;
        }
        int index = Math.clamp(page, 1, screens.size()) - 1;
        var pages = book ? WrappedBook.pages(screens) : java.util.List.<Component>of();
        scheduler.runSync(() -> {
            ServerPlayer player = PlayerLookup.online(uuid);
            if (player == null) return;
            if (!pages.isEmpty() && player.containerMenu == player.inventoryMenu) {
                io.paradaux.hibernia.framework.menu.ReadOnlyBook.open(player, "Treasury Wrapped", "Treasury", pages);
                return;
            }
            var screen = screens.get(index);
            player.sendSystemMessage(Component.literal(screen.title()).withStyle(net.minecraft.ChatFormatting.BOLD));
            for (var segments : screen.lines()) {
                var line = Component.empty();
                for (var segment : segments) {
                    line.append(Component.literal(segment.text()).withStyle(style(segment.style())));
                }
                player.sendSystemMessage(line);
            }
            if (screens.size() > 1) {
                var nav = Component.empty();
                if (index > 0) nav.append(button("treasury.wrapped.button.back", index)).append("  ");
                nav.append(toMinecraft(message.component("treasury.wrapped.page", "page", index + 1, "pages", screens.size())));
                if (index + 1 < screens.size()) nav.append("  ").append(button("treasury.wrapped.button.next", index + 2));
                player.sendSystemMessage(nav);
            }
        });
    }

    private Component button(String action, int page) {
        return toMinecraft(message.component(action)).copy().withStyle(s -> s.withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/treasury wrapped " + page)));
    }

    private static Style style(WrappedRecap.Style style) {
        return switch (style) {
            case PLAIN -> Style.EMPTY;
            case HIGHLIGHT -> Style.EMPTY.withColor(0xaabfff);
            case MONEY -> Style.EMPTY.withColor(0x55ff55);
            case MUTED -> Style.EMPTY.withColor(0xb8b8b8);
            case STRONG -> Style.EMPTY.withBold(true);
        };
    }
}
