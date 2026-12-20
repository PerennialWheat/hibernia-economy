package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.common.AmountInput;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;

/**
 * Explicitly-typed payment from the sender's own personal account into a chosen
 * account: {@code /pay-account <player|business|government|account> <name|id> <amount> [memo]}.
 */
@Command({"pay-account", "paya"})
@Permission("treasury.pay")
public class PayAccountCommand implements CommandHandler {

    private static final String USAGE =
            "Usage: /pay-account <player|business|government|account> <name|id> <amount> [memo]";

    private final AccountService accountService;
    private final LedgerService ledgerService;
    private final Message message;
    private final AccountResolver accountResolver;

    @Inject
    public PayAccountCommand(
            AccountService accountService,
            LedgerService ledgerService,
            Message message,
            AccountResolver accountResolver) {
        this.accountService = accountService;
        this.ledgerService = ledgerService;
        this.message = message;
        this.accountResolver = accountResolver;
    }

    @Route("")
    @Description("Pay a specific account by type")
    public void root(@Sender ServerPlayer sender) {
        sender.sendSystemMessage(Component.literal(USAGE).withColor(0xFFFF55));
    }

    @Route("<type> <account> <amount>")
    @Async
    @Description("Pay an explicitly-typed account from your own account")
    public void payAccount(
            @Sender ServerPlayer sender,
            @Arg("type") String type,
            @Arg("account") String account,
            @Arg("amount") BigDecimal amount) {
        doPay(sender, type, account, amount, null);
    }

    @Route("<type> <account> <amount> <memo>")
    @Async
    @Description("Pay an explicitly-typed account from your own account with a memo")
    public void payAccountMemo(
            @Sender ServerPlayer sender,
            @Arg("type") String type,
            @Arg("account") String account,
            @Arg("amount") BigDecimal amount,
            @GreedyArg("memo") String memo) {
        doPay(sender, type, account, amount, memo);
    }

    private void doPay(ServerPlayer sender, String type, String account, BigDecimal amount, String memo) {
        BigDecimal normalized = AmountInput.positive(amount).orElse(null);
        if (normalized == null) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }

        AccountResolver.Resolved target = accountResolver.resolve(sender, "target", type, account, true);
        if (target == null) return;
        var targetAccount = accountService.getAccountById(target.accountId());
        if (targetAccount == null || targetAccount.isArchived()) {
            message.send(sender, "treasury.pay.target-archived");
            return;
        }

        int senderAccountId = accountService.getOrCreatePersonalAccountId(sender.getUUID());
        if (senderAccountId == target.accountId()) {
            message.send(sender, "treasury.pay.self");
            return;
        }

        String senderName = sender.getGameProfile().getName();
        String memoLine = memo != null
                ? "Payment from " + senderName + " to " + target.label() + ": " + memo
                : "Payment from " + senderName + " to " + target.label();

        PersonalAccountPayment.pay(
                sender,
                senderAccountId,
                target::accountId,
                target.label(),
                normalized,
                memoLine,
                null,
                accountService,
                ledgerService,
                message);
    }
}
