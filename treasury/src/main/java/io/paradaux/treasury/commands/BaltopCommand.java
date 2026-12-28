package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.services.PlayerDirectoryService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import io.paradaux.treasury.model.Page;
import io.paradaux.treasury.model.economy.BalanceEntry;
import io.paradaux.treasury.services.AccountService;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

@Command({"baltop"})
@Permission("treasury.baltop")
public class BaltopCommand implements CommandHandler {

    private static final int PAGE_SIZE = 10;

    private final HiberniaScheduler scheduler;
    private final AccountService accountService;
    private final PlayerDirectoryService playerDirectory;
    private final Message message;

    @Inject
    public BaltopCommand(
            HiberniaScheduler scheduler,
            AccountService accountService,
            PlayerDirectoryService playerDirectory,
            Message message) {
        this.scheduler = scheduler;
        this.playerDirectory = playerDirectory;
        this.accountService = accountService;
        this.message = message;
    }

    @Route("help")
    @Description("Show /baltop help")
    public void help(@Sender CommandSourceStack sender) {
        message.send(sender, "treasury.help.balance");
    }

    @Route("")
    @Async
    @Description("View top balances")
    public void baltop(@Sender CommandSourceStack sender) {
        showBaltop(sender, 1);
    }

    @Route("<page>")
    @Async
    @Description("View top balances")
    public void baltopPage(@Sender CommandSourceStack sender, @Arg("page") int page) {
        showBaltop(sender, page);
    }

    // Not @Async: who is online, and who the sender can see, is read on the main
    // thread. The balance lookup then runs off it.
    @Route("online")
    @Description("View top balances among online players")
    public void baltopOnline(@Sender CommandSourceStack sender) {
        showOnlineBaltop(sender, 1);
    }

    @Route("online <page>")
    @Description("View top balances among online players")
    public void baltopOnlinePage(@Sender CommandSourceStack sender, @Arg("page") int page) {
        showOnlineBaltop(sender, page);
    }

    private void showBaltop(CommandSourceStack sender, int page) {
        int offset = offsetFor(page);
        if (offset < 0) {
            message.send(sender, "treasury.baltop.empty");
            return;
        }

        Page<BalanceEntry> result = accountService.getTopBalances(offset, PAGE_SIZE);

        if (result.items().isEmpty()) {
            message.send(sender, "treasury.baltop.empty");
            return;
        }

        message.send(
                sender,
                "treasury.baltop.header",
                "page",
                String.valueOf(result.pageNumber()),
                "pages",
                String.valueOf(result.totalPages()));

        sendEntries(sender, result, offset, entry -> PlayerLookup.nameOf(entry.getOwnerUuid(), playerDirectory, entry.getDisplayName()));

        if (result.hasMore()) {
            message.send(sender, "treasury.baltop.footer", "next", String.valueOf(result.pageNumber() + 1));
        }
    }

    private void showOnlineBaltop(CommandSourceStack sender, int page) {
        Map<UUID, String> visible = visibleOnlinePlayers(sender);
        scheduler.runAsync(() -> {
            int offset = offsetFor(page);
            if (offset < 0) {
                message.send(sender, "treasury.baltop.online.empty");
                return;
            }

            Page<BalanceEntry> result = accountService.getTopBalancesAmong(visible.keySet(), offset, PAGE_SIZE);

            if (result.items().isEmpty()) {
                message.send(sender, "treasury.baltop.online.empty");
                return;
            }

            message.send(
                    sender,
                    "treasury.baltop.online.header",
                    "page",
                    String.valueOf(result.pageNumber()),
                    "pages",
                    String.valueOf(result.totalPages()));

            sendEntries(
                    sender,
                    result,
                    offset,
                    entry -> visible.getOrDefault(entry.getOwnerUuid(), entry.getDisplayName()));

            if (result.hasMore()) {
                message.send(sender, "treasury.baltop.online.footer", "next", String.valueOf(result.pageNumber() + 1));
            }
        });
    }

    // Snapshot the viewer's online roster on the server thread. Console sees everyone.
    private static Map<UUID, String> visibleOnlinePlayers(CommandSourceStack sender) {
        Map<UUID, String> visible = new HashMap<>();
        for (ServerPlayer online : sender.getServer().getPlayerList().getPlayers()) {
            if (sender.getEntity() instanceof ServerPlayer viewer && viewer != online
                    && (!online.broadcastToPlayer(viewer) || online.isInvisibleTo(viewer))) continue;
            visible.put(online.getUUID(), online.getGameProfile().getName());
        }
        return visible;
    }

    /** Zero-based row offset for a page; pages below 1 show page 1, and -1 means the offset overflows. */
    private static int offsetFor(int page) {
        long requestedOffset = (long) (Math.max(page, 1) - 1) * PAGE_SIZE;
        return requestedOffset > Integer.MAX_VALUE ? -1 : (int) requestedOffset;
    }

    private void sendEntries(
            CommandSourceStack sender, Page<BalanceEntry> result, int offset, Function<BalanceEntry, String> names) {
        for (int i = 0; i < result.items().size(); i++) {
            BalanceEntry entry = result.items().get(i);
            message.send(
                    sender,
                    "treasury.baltop.entry",
                    "rank",
                    String.valueOf(offset + i + 1),
                    "player",
                    names.apply(entry),
                    "balance",
                    accountService.formatAmount(entry.getBalance()));
        }
    }

}
