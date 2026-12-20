package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.common.AmountInput;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.internal.model.config.EconomyConfiguration;
import io.paradaux.treasury.internal.utils.Money;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

@Command({"eco"})
@Permission("treasury.eco")
public class EcoCommand implements CommandHandler {

    private final AccountService accountService;
    private final LedgerService ledgerService;
    private final PlayerDirectoryService playerDirectory;
    private final Message message;
    private final EconomyConfiguration economyConfig;

    @Inject
    public EcoCommand(
            AccountService accountService,
            LedgerService ledgerService,
            PlayerDirectoryService playerDirectory,
            Message message,
            EconomyConfiguration economyConfig) {
        this.accountService = accountService;
        this.ledgerService = ledgerService;
        this.playerDirectory = playerDirectory;
        this.message = message;
        this.economyConfig = economyConfig;
    }

    @Route("")
    @Description("Show /eco help")
    public void root(@Sender CommandSourceStack sender) {
        message.send(sender, "treasury.help.eco");
    }

    @Route("help")
    @Description("Show /eco help")
    public void help(@Sender CommandSourceStack sender) {
        message.send(sender, "treasury.help.eco");
    }

    @Route("give <target> <amount>")
    @Permission("treasury.eco.give")
    @Async
    @Description("Give money to a player")
    public void give(@Sender CommandSourceStack sender, @Arg("target") String targetName, @Arg("amount") BigDecimal amount) {
        Optional<PlayerLookup.Known> found = PlayerLookup.resolve(targetName, playerDirectory);
        if (found.isEmpty()) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        PlayerLookup.Known target = found.get();
        BigDecimal normalized = AmountInput.positive(amount).orElse(null);
        if (normalized == null) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        UUID adminUuid = CommandSenders.actorOf(sender);
        String actorName = sender.getTextName();
        try {
            ledgerService.adminGive(target.uuid(), normalized, "Admin give by " + actorName, adminUuid);
        } catch (IllegalStateException | IllegalArgumentException e) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        String formattedAmount = accountService.formatAmount(normalized);
        message.send(sender, "treasury.eco.give.success", "amount", formattedAmount, "target", target.name());
        ServerPlayer onlineTarget = PlayerLookup.online(target.uuid());
        if (onlineTarget != null) {
            message.send(onlineTarget, "treasury.eco.give.notify", "amount", formattedAmount);
        }
    }

    @Route("take <target> <amount>")
    @Permission("treasury.eco.take")
    @Async
    @Description("Take money from a player")
    public void take(@Sender CommandSourceStack sender, @Arg("target") String targetName, @Arg("amount") BigDecimal amount) {
        Optional<PlayerLookup.Known> found = PlayerLookup.resolve(targetName, playerDirectory);
        if (found.isEmpty()) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        PlayerLookup.Known target = found.get();
        BigDecimal normalized = AmountInput.positive(amount).orElse(null);
        if (normalized == null) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        int targetAccountId = accountService.getOrCreatePersonalAccountId(target.uuid());
        BigDecimal targetBalance = accountService.getBalanceReadOnly(targetAccountId);
        if (targetBalance.compareTo(normalized) < 0) {
            message.send(sender, "treasury.eco.take.insufficient",
                    "target", target.name(),
                    "balance", accountService.formatAmount(targetBalance));
            return;
        }
        UUID adminUuid = CommandSenders.actorOf(sender);
        String actorName = sender.getTextName();
        try {
            ledgerService.adminTake(target.uuid(), normalized, "Admin take by " + actorName, adminUuid);
        } catch (IllegalStateException e) {
            BigDecimal currentBalance = accountService.getBalanceReadOnly(targetAccountId);
            message.send(sender, "treasury.eco.take.insufficient",
                    "target", target.name(),
                    "balance", accountService.formatAmount(currentBalance));
            return;
        }
        String formattedAmount = accountService.formatAmount(normalized);
        message.send(sender, "treasury.eco.take.success", "amount", formattedAmount, "target", target.name());
        ServerPlayer onlineTarget = PlayerLookup.online(target.uuid());
        if (onlineTarget != null) {
            message.send(onlineTarget, "treasury.eco.take.notify", "amount", formattedAmount);
        }
    }

    @Route("set <target> <amount>")
    @Permission("treasury.eco.set")
    @Async
    @Description("Set a player's balance")
    public void set(@Sender CommandSourceStack sender, @Arg("target") String targetName, @Arg("amount") BigDecimal amount) {
        Optional<PlayerLookup.Known> found = PlayerLookup.resolve(targetName, playerDirectory);
        if (found.isEmpty()) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        PlayerLookup.Known target = found.get();
        BigDecimal normalized = AmountInput.nonNegative(amount).orElse(null);
        if (normalized == null) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        UUID adminUuid = CommandSenders.actorOf(sender);
        String actorName = sender.getTextName();
        ledgerService.adminSet(target.uuid(), normalized, "Admin set balance by " + actorName, adminUuid);
        String formattedAmount = accountService.formatAmount(normalized);
        message.send(sender, "treasury.eco.set.success", "target", target.name(), "amount", formattedAmount);
        ServerPlayer onlineTarget = PlayerLookup.online(target.uuid());
        if (onlineTarget != null) {
            message.send(onlineTarget, "treasury.eco.set.notify", "amount", formattedAmount);
        }
    }

    @Route("reset <target>")
    @Permission("treasury.eco.reset")
    @Async
    @Description("Reset a player's balance to the starting amount")
    public void reset(@Sender CommandSourceStack sender, @Arg("target") String targetName) {
        Optional<PlayerLookup.Known> found = PlayerLookup.resolve(targetName, playerDirectory);
        if (found.isEmpty()) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        PlayerLookup.Known target = found.get();
        UUID adminUuid = CommandSenders.actorOf(sender);
        ledgerService.adminReset(target.uuid(), adminUuid);
        BigDecimal startingBalance = Money.normalize(economyConfig.getStartingBalance());
        String formattedAmount = accountService.formatAmount(startingBalance);
        message.send(sender, "treasury.eco.reset.success", "target", target.name(), "amount", formattedAmount);
        ServerPlayer onlineTarget = PlayerLookup.online(target.uuid());
        if (onlineTarget != null) {
            message.send(onlineTarget, "treasury.eco.reset.notify", "amount", formattedAmount);
        }
    }
}
