package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.model.Page;
import io.paradaux.treasury.model.economy.BalanceEntry;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import net.minecraft.commands.CommandSourceStack;

@Command({"baltop"})
@Permission("treasury.baltop")
public class BaltopCommand implements CommandHandler {

    private static final int PAGE_SIZE = 10;

    private final AccountService accountService;
    private final PlayerDirectoryService playerDirectory;
    private final Message message;

    @Inject
    public BaltopCommand(AccountService accountService, PlayerDirectoryService playerDirectory, Message message) {
        this.accountService = accountService;
        this.playerDirectory = playerDirectory;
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

    private void showBaltop(CommandSourceStack sender, int page) {
        if (page < 1) page = 1;
        long requestedOffset = (long) (page - 1) * PAGE_SIZE;
        if (requestedOffset > Integer.MAX_VALUE) {
            message.send(sender, "treasury.baltop.empty");
            return;
        }
        int offset = (int) requestedOffset;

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

        for (int i = 0; i < result.items().size(); i++) {
            BalanceEntry entry = result.items().get(i);
            String playerName = PlayerLookup.nameOf(entry.getOwnerUuid(), playerDirectory, entry.getDisplayName());
            message.send(
                    sender,
                    "treasury.baltop.entry",
                    "rank",
                    String.valueOf(offset + i + 1),
                    "player",
                    playerName,
                    "balance",
                    accountService.formatAmount(entry.getBalance()));
        }

        if (result.hasMore()) {
            message.send(sender, "treasury.baltop.footer", "next", String.valueOf(page + 1));
        }
    }
}
