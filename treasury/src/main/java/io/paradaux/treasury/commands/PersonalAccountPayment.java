package io.paradaux.treasury.commands;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.LedgerService;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.function.IntSupplier;

/** Shared "pay from the sender's own personal account" orchestration behind {@code /pay} and {@code /pay-account}. */
final class PersonalAccountPayment {

    private PersonalAccountPayment() {}

    static boolean pay(ServerPlayer sender, int senderAccountId, IntSupplier targetAccountId, String targetLabel,
                       BigDecimal amount, String memoLine, String pluginSystem,
                       AccountService accountService, LedgerService ledgerService, Message message) {
        if (memoLine.length() > TransferRequest.MAX_MESSAGE_LENGTH) {
            message.send(sender, "treasury.pay.memo-too-long");
            return false;
        }
        BigDecimal senderBalance = accountService.getBalanceReadOnly(senderAccountId);
        if (senderBalance.compareTo(amount) < 0) {
            message.send(sender, "treasury.pay.insufficient", "balance", accountService.formatAmount(senderBalance));
            return false;
        }

        try {
            ledgerService.transfer(new TransferRequest(
                    senderAccountId,
                    targetAccountId.getAsInt(),
                    amount,
                    memoLine,
                    sender.getUUID(),
                    null,
                    pluginSystem,
                    null));
        } catch (IllegalStateException e) {
            BigDecimal current = accountService.getBalanceReadOnly(senderAccountId);
            message.send(sender, "treasury.pay.insufficient", "balance", accountService.formatAmount(current));
            return false;
        }

        message.send(
                sender, "treasury.pay.success", "target", targetLabel, "amount", accountService.formatAmount(amount));
        return true;
    }
}
