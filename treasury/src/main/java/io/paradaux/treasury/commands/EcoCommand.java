package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.common.AmountInput;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.commands.resolvers.KnownPlayer;
import io.paradaux.treasury.commands.resolvers.KnownPlayerLookup;
import io.paradaux.treasury.commands.resolvers.PlayerName;
import io.paradaux.treasury.internal.model.config.EconomyConfiguration;
import io.paradaux.treasury.internal.utils.Money;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.AdminConfirmationService;
import io.paradaux.treasury.services.LedgerService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.UUID;

@Command({"eco"})
@Permission("treasury.eco")
public class EcoCommand implements CommandHandler {

    private final AccountService accountService;
    private final LedgerService ledgerService;
    private final Message message;
    private final EconomyConfiguration economyConfig;
    private final KnownPlayerLookup knownPlayers;
    private final AdminConfirmationService confirmations;

    @Inject
    public EcoCommand(
            AccountService accountService,
            LedgerService ledgerService,
            Message message,
            EconomyConfiguration economyConfig,
            KnownPlayerLookup knownPlayers,
            AdminConfirmationService confirmations) {
        this.accountService = accountService;
        this.ledgerService = ledgerService;
        this.message = message;
        this.economyConfig = economyConfig;
        this.knownPlayers = knownPlayers;
        this.confirmations = confirmations;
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
    public void give(
            @Sender CommandSourceStack sender, @Arg("target") PlayerName targetName, @Arg("amount") BigDecimal amount) {
        KnownPlayer target = knownPlayers.find(targetName);
        if (target == null) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        BigDecimal normalized = AmountInput.positive(amount).orElse(null);
        if (normalized == null) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        UUID adminUuid = CommandSenders.actorOf(sender);
        String actorName = sender.getTextName();
        try {
            ledgerService.adminGive(target.getUniqueId(), normalized, "Admin give by " + actorName, adminUuid);
        } catch (IllegalStateException | IllegalArgumentException e) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        String formattedAmount = accountService.formatAmount(normalized);
        message.send(sender, "treasury.eco.give.success", "amount", formattedAmount, "target", target.getName());
        ServerPlayer onlineTarget = PlayerLookup.online(target.getUniqueId());
        if (onlineTarget != null) {
            message.send(onlineTarget, "treasury.eco.give.notify", "amount", formattedAmount);
        }
    }

    @Route("take <target> <amount>")
    @Permission("treasury.eco.take")
    @Async
    @Description("Take money from a player")
    public void take(
            @Sender CommandSourceStack sender, @Arg("target") PlayerName targetName, @Arg("amount") BigDecimal amount) {
        KnownPlayer target = knownPlayers.find(targetName);
        if (target == null) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        BigDecimal normalized = AmountInput.positive(amount).orElse(null);
        if (normalized == null) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        int targetAccountId = accountService.getOrCreatePersonalAccountId(target.getUniqueId());
        BigDecimal targetBalance = accountService.getBalanceReadOnly(targetAccountId);
        if (targetBalance.compareTo(normalized) < 0) {
            message.send(sender, "treasury.eco.take.insufficient",
                    "target", target.getName(),
                    "balance", accountService.formatAmount(targetBalance));
            return;
        }
        UUID adminUuid = CommandSenders.actorOf(sender);
        String actorName = sender.getTextName();
        try {
            ledgerService.adminTake(target.getUniqueId(), normalized, "Admin take by " + actorName, adminUuid);
        } catch (IllegalStateException e) {
            BigDecimal currentBalance = accountService.getBalanceReadOnly(targetAccountId);
            message.send(sender, "treasury.eco.take.insufficient",
                    "target", target.getName(),
                    "balance", accountService.formatAmount(currentBalance));
            return;
        }
        String formattedAmount = accountService.formatAmount(normalized);
        message.send(sender, "treasury.eco.take.success", "amount", formattedAmount, "target", target.getName());
        ServerPlayer onlineTarget = PlayerLookup.online(target.getUniqueId());
        if (onlineTarget != null) {
            message.send(onlineTarget, "treasury.eco.take.notify", "amount", formattedAmount);
        }
    }

    @Route("set <target> <amount>")
    @Permission("treasury.eco.set")
    @Async
    @Description("Set a player's balance (asks for confirmation)")
    public void set(
            @Sender CommandSourceStack sender, @Arg("target") PlayerName targetName, @Arg("amount") BigDecimal amount) {
        doSet(sender, targetName, amount, false);
    }

    @Route("set <target> <amount> confirm")
    @Permission("treasury.eco.set")
    @Async
    @Description("Confirm setting a player's balance")
    public void setConfirm(
            @Sender CommandSourceStack sender, @Arg("target") PlayerName targetName, @Arg("amount") BigDecimal amount) {
        doSet(sender, targetName, amount, true);
    }

    private void doSet(CommandSourceStack sender, PlayerName targetName, BigDecimal amount, boolean confirmed) {
        KnownPlayer target = knownPlayers.find(targetName);
        if (target == null) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        BigDecimal normalized = AmountInput.nonNegative(amount).orElse(null);
        if (normalized == null) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        UUID adminUuid = CommandSenders.actorOf(sender);
        String action = "eco set " + target.getUniqueId() + " " + normalized.toPlainString();
        String formattedAmount = accountService.formatAmount(normalized);
        if (!AdminConfirmations.confirmed(confirmations, sender, adminUuid, action, confirmed)) {
            message.send(
                    sender,
                    confirmed ? "treasury.admin.confirm.expired" : "treasury.eco.set.confirm",
                    "target",
                    target.getName(),
                    "amount",
                    formattedAmount,
                    "command",
                    "/eco set " + target.getName() + " " + normalized.toPlainString() + " confirm",
                    "seconds",
                    AdminConfirmationService.TTL_SECONDS);
            return;
        }

        ledgerService.adminSet(target.getUniqueId(), normalized, "Admin set balance by " + sender.getTextName(), adminUuid);

        message.send(sender, "treasury.eco.set.success", "target", target.getName(), "amount", formattedAmount);
        ServerPlayer onlineTarget = PlayerLookup.online(target.getUniqueId());
        if (onlineTarget != null) {
            message.send(onlineTarget, "treasury.eco.set.notify", "amount", formattedAmount);
        }
    }

    @Route("reset <target>")
    @Permission("treasury.eco.reset")
    @Async
    @Description("Reset a player's balance to the starting amount (asks for confirmation)")
    public void reset(@Sender CommandSourceStack sender, @Arg("target") PlayerName targetName) {
        doReset(sender, targetName, false);
    }

    @Route("reset <target> confirm")
    @Permission("treasury.eco.reset")
    @Async
    @Description("Confirm resetting a player's balance")
    public void resetConfirm(@Sender CommandSourceStack sender, @Arg("target") PlayerName targetName) {
        doReset(sender, targetName, true);
    }

    private void doReset(CommandSourceStack sender, PlayerName targetName, boolean confirmed) {
        KnownPlayer target = knownPlayers.find(targetName);
        if (target == null) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        UUID adminUuid = CommandSenders.actorOf(sender);
        BigDecimal startingBalance = Money.normalize(economyConfig.getStartingBalance());
        String formattedAmount = accountService.formatAmount(startingBalance);
        String action = "eco reset " + target.getUniqueId();
        if (!AdminConfirmations.confirmed(confirmations, sender, adminUuid, action, confirmed)) {
            message.send(
                    sender,
                    confirmed ? "treasury.admin.confirm.expired" : "treasury.eco.reset.confirm",
                    "target",
                    target.getName(),
                    "amount",
                    formattedAmount,
                    "command",
                    "/eco reset " + target.getName() + " confirm",
                    "seconds",
                    AdminConfirmationService.TTL_SECONDS);
            return;
        }

        ledgerService.adminReset(target.getUniqueId(), adminUuid);

        message.send(sender, "treasury.eco.reset.success", "target", target.getName(), "amount", formattedAmount);
        ServerPlayer onlineTarget = PlayerLookup.online(target.getUniqueId());
        if (onlineTarget != null) {
            message.send(onlineTarget, "treasury.eco.reset.notify", "amount", formattedAmount);
        }
    }
}
