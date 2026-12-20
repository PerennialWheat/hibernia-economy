package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.Optional;

@Command({"bal", "balance", "money"})
@Permission("treasury.balance")
public class BalanceCommand implements CommandHandler {

    private final AccountService accountService;
    private final PlayerDirectoryService playerDirectory;
    private final Message message;

    @Inject
    public BalanceCommand(AccountService accountService,
                          PlayerDirectoryService playerDirectory,
                          Message message) {
        this.accountService = accountService;
        this.playerDirectory = playerDirectory;
        this.message = message;
    }

    @Route("help")
    @Description("Show /balance help")
    public void help(@Sender CommandSourceStack sender) {
        message.send(sender, "treasury.help.balance");
    }

    @Route("")
    @Async
    @Description("Check your balance")
    public void balance(@Sender ServerPlayer sender) {
        int accountId = accountService.getOrCreatePersonalAccountId(sender.getUUID());
        BigDecimal balance = accountService.getBalanceReadOnly(accountId);
        message.send(sender, "treasury.balance.self",
                "balance", accountService.formatAmount(balance));
    }

    @Route("<target>")
    @Permission("treasury.balance.others")
    @Async
    @Description("Check another player's balance")
    public void balanceOther(@Sender CommandSourceStack sender,
                             @Arg("target") String targetName) {
        Optional<PlayerLookup.Known> resolved = PlayerLookup.resolve(targetName, playerDirectory);
        if (resolved.isEmpty()) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        PlayerLookup.Known target = resolved.get();
        BigDecimal balance = accountService.getBalanceByOwnerUuid(target.uuid());
        message.send(sender, "treasury.balance.other",
                "player", target.name(),
                "balance", accountService.formatAmount(balance));
    }
}
