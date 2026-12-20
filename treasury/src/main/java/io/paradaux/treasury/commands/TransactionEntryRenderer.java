package io.paradaux.treasury.commands;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.model.economy.TransactionEntry;
import io.paradaux.treasury.services.AccountService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Renders a transaction as a {@code treasury.transactions.entry} line. */
final class TransactionEntryRenderer {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("MM/dd HH:mm").withZone(ZoneId.systemDefault());

    private TransactionEntryRenderer() {}

    static void send(CommandSourceStack recipient, Message message, AccountService accountService, TransactionEntry entry) {
        render(recipient, message, accountService, entry);
    }

    static void send(ServerPlayer recipient, Message message, AccountService accountService, TransactionEntry entry) {
        render(recipient, message, accountService, entry);
    }

    private static void render(Object recipient, Message message, AccountService accountService, TransactionEntry entry) {
        String formattedAmount = accountService.formatAmount(entry.getAmount().abs());
        String sign = entry.getAmount().signum() >= 0 ? "+" : "-";
        Component coloredAmount = Component.text(
                sign + formattedAmount, entry.getAmount().signum() >= 0 ? NamedTextColor.GREEN : NamedTextColor.RED);
        String memo = entry.getMemo() != null ? entry.getMemo() : entry.getMessage();
        if (memo == null) memo = "—";
        if (entry.getPayoutCategory() != null)
            memo = "[" + entry.getPayoutCategory().name() + "] " + memo;
        String time = entry.getSettlementTime() != null ? TIME_FMT.format(entry.getSettlementTime()) : "—";

        if (recipient instanceof ServerPlayer player) {
            message.send(player,
                    "treasury.transactions.entry",
                    "txn", String.valueOf(entry.getTxnId()),
                    "amount", coloredAmount,
                    "memo", memo,
                    "time", time);
        } else if (recipient instanceof CommandSourceStack source) {
            message.send(source,
                    "treasury.transactions.entry",
                    "txn", String.valueOf(entry.getTxnId()),
                    "amount", coloredAmount,
                    "memo", memo,
                    "time", time);
        }
    }
}
