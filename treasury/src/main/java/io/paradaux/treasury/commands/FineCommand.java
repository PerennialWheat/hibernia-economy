package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.internal.utils.MiniMessageText;
import io.paradaux.treasury.internal.utils.Money;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.model.economy.GovernmentFine;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.FineWebhookService;
import io.paradaux.treasury.services.GovService;
import io.paradaux.treasury.services.MembershipService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import io.paradaux.treasury.services.exceptions.FineAlreadyRevokedException;
import io.paradaux.treasury.services.exceptions.FineNotFoundException;
import io.paradaux.treasury.services.exceptions.GovAccountNotFoundException;
import io.paradaux.treasury.services.exceptions.InsufficientFineFundsException;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Command({"fine"})
@Permission("treasury.gov.fine")
public class FineCommand implements CommandHandler {

    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final AccountService accountService;
    private final GovService govService;
    private final MembershipService membershipService;
    private final PlayerDirectoryService playerDirectory;
    private final FineWebhookService fineWebhook;
    private final Message message;

    @Inject
    public FineCommand(
            AccountService accountService,
            GovService govService,
            MembershipService membershipService,
            PlayerDirectoryService playerDirectory,
            FineWebhookService fineWebhook,
            Message message) {
        this.accountService = accountService;
        this.govService = govService;
        this.membershipService = membershipService;
        this.playerDirectory = playerDirectory;
        this.fineWebhook = fineWebhook;
        this.message = message;
    }

    @Route("")
    @Description("Show /fine help")
    public void root(@Sender ServerPlayer sender) {
        message.send(sender, "treasury.help.fine");
    }

    @Route("help")
    @Description("Show /fine help")
    public void help(@Sender ServerPlayer sender) {
        message.send(sender, "treasury.help.fine");
    }

    @Route("issue <account> <player> <amount> <reason>")
    @Async
    @Description("Issue a fine paid into a government account")
    public void issue(
            @Sender ServerPlayer sender,
            @Arg("account") String accountName,
            @Arg("player") String targetName,
            @Arg("amount") BigDecimal amount,
            @GreedyArg("reason") String reason) {
        Account account = resolveGovAccount(accountName, sender);
        if (account == null) return;
        if (!canFineFrom(sender, account)) {
            message.send(sender, "treasury.gov.no-access");
            return;
        }

        Optional<PlayerLookup.Known> found = PlayerLookup.resolve(targetName, playerDirectory);
        if (found.isEmpty()) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        UUID targetUuid = found.get().uuid();
        String resolvedName = found.get().name();

        try {
            Money.requirePositive(amount, "fine amount > 0");
        } catch (IllegalArgumentException e) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }

        GovernmentFine fine;
        try {
            fine = govService.issueFine(targetUuid, account.getAccountId(), amount, reason, sender.getUUID());
        } catch (InsufficientFineFundsException e) {
            message.send(sender, "treasury.fine.insufficient", "player", resolvedName);
            return;
        } catch (GovAccountNotFoundException e) {
            message.send(sender, "treasury.gov.not-found", "account", e.getIdentifier());
            return;
        } catch (IllegalArgumentException e) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }

        String formattedAmount = accountService.formatAmount(fine.getAmount());
        message.send(sender, "treasury.fine.issued", "player", resolvedName, "amount", formattedAmount, "reason", reason);

        ServerPlayer online = PlayerLookup.online(targetUuid);
        if (online != null) {
            message.send(online, "treasury.fine.issued.notify", "amount", formattedAmount, "reason", reason);
        }
        fineWebhook.sendFineIssued(fine);
    }

    @Route("firm <account> <firm> <amount> <reason>")
    @Async
    @Description("Fine a firm's business account, paid into a government account")
    public void fineFirm(
            @Sender ServerPlayer sender,
            @Arg("account") String accountName,
            @Arg("firm") String firmAccountName,
            @Arg("amount") BigDecimal amount,
            @GreedyArg("reason") String reason) {
        Account govAccount = resolveGovAccount(accountName, sender);
        if (govAccount == null) return;
        if (!canFineFrom(sender, govAccount)) {
            message.send(sender, "treasury.gov.no-access");
            return;
        }

        Account business = accountService.resolveBusinessAccountByToken(firmAccountName);
        if (business == null) {
            message.send(sender, "treasury.fine.firm.not-found", "firm", firmAccountName);
            return;
        }

        try {
            Money.requirePositive(amount, "fine amount > 0");
        } catch (IllegalArgumentException e) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }

        GovernmentFine fine;
        try {
            fine = govService.issueFine(business.getAccountId(), govAccount.getAccountId(), amount, reason, sender.getUUID());
        } catch (InsufficientFineFundsException e) {
            message.send(sender, "treasury.fine.firm.insufficient", "firm", business.getDisplayName());
            return;
        } catch (GovAccountNotFoundException e) {
            message.send(sender, "treasury.gov.not-found", "account", e.getIdentifier());
            return;
        }

        String formattedAmount = accountService.formatAmount(fine.getAmount());
        message.send(sender, "treasury.fine.firm.issued",
                "firm", business.getDisplayName(), "amount", formattedAmount, "reason", reason);
        fineWebhook.sendFineIssued(fine);
    }

    @Route("account <account> <id> <amount> <reason>")
    @Async
    @Description("Fine an account by number, paid into a government account")
    public void fineAccount(
            @Sender ServerPlayer sender,
            @Arg("account") String accountName,
            @Arg("id") int debtorAccountId,
            @Arg("amount") BigDecimal amount,
            @GreedyArg("reason") String reason) {
        Account government = resolveGovAccount(accountName, sender);
        if (government == null) return;
        if (!canFineFrom(sender, government)) {
            message.send(sender, "treasury.gov.no-access");
            return;
        }
        try {
            Money.requirePositive(amount, "fine amount > 0");
        } catch (IllegalArgumentException e) {
            message.send(sender, "treasury.general.invalid-amount");
            return;
        }
        Account debtor = accountService.getAccountById(debtorAccountId);
        if (debtor == null || debtor.isArchived()) {
            message.send(sender, "treasury.account.target.not-found", "id", String.valueOf(debtorAccountId));
            return;
        }
        if (debtor.getAccountType() == AccountType.SYSTEM && !sender.hasPermissions(2)) {
            message.send(sender, "treasury.gov.no-access");
            return;
        }
        if (debtorAccountId == government.getAccountId()) {
            message.send(sender, "treasury.gov.account.transfer.same-account", "name", debtor.getDisplayName());
            return;
        }

        GovernmentFine fine;
        try {
            fine = govService.issueFine(debtorAccountId, government.getAccountId(), amount, reason, sender.getUUID());
        } catch (InsufficientFineFundsException e) {
            message.send(sender, "treasury.fine.account.insufficient", "account", debtor.getDisplayName());
            return;
        } catch (GovAccountNotFoundException e) {
            message.send(sender, "treasury.gov.not-found", "account", e.getIdentifier());
            return;
        }
        String formattedAmount = accountService.formatAmount(fine.getAmount());
        message.send(sender, "treasury.fine.account.issued",
                "account", debtor.getDisplayName(), "amount", formattedAmount, "reason", reason);
        if (fine.getPlayerUuid() != null) {
            ServerPlayer online = PlayerLookup.online(fine.getPlayerUuid());
            if (online != null) {
                message.send(online, "treasury.fine.issued.notify", "amount", formattedAmount, "reason", reason);
            }
        }
        fineWebhook.sendFineIssued(fine);
    }

    @Route("revoke <id>")
    @Async
    @Description("Revoke a previously issued fine")
    public void revoke(@Sender ServerPlayer sender, @Arg("id") long fineId) {
        GovernmentFine existing = govService.getFine(fineId);
        if (existing == null) {
            message.send(sender, "treasury.fine.not-found", "id", String.valueOf(fineId));
            return;
        }
        Account account = accountService.getAccountById(existing.getGovAccountId());
        if (account == null) {
            message.send(sender, "treasury.gov.not-found", "account", String.valueOf(existing.getGovAccountId()));
            return;
        }
        if (!canFineFrom(sender, account)) {
            message.send(sender, "treasury.gov.no-access");
            return;
        }

        GovernmentFine fine;
        try {
            fine = govService.revokeFine(fineId, sender.getUUID());
        } catch (FineNotFoundException e) {
            message.send(sender, "treasury.fine.not-found", "id", String.valueOf(fineId));
            return;
        } catch (FineAlreadyRevokedException e) {
            message.send(sender, "treasury.fine.already-revoked", "id", String.valueOf(fineId));
            return;
        } catch (GovAccountNotFoundException e) {
            message.send(sender, "treasury.gov.not-found", "account", e.getIdentifier());
            return;
        }

        String playerName = resolveDebtorLabel(fine);
        String formattedAmount = accountService.formatAmount(fine.getAmount());
        message.send(sender, "treasury.fine.revoked",
                "id", String.valueOf(fineId), "player", playerName, "amount", formattedAmount);

        if (fine.getPlayerUuid() != null) {
            ServerPlayer online = PlayerLookup.online(fine.getPlayerUuid());
            if (online != null) {
                message.send(online, "treasury.fine.revoked.notify", "amount", formattedAmount, "reason", fine.getReason());
            }
        }
        fineWebhook.sendFineRevoked(fine);
    }

    @Route("list")
    @Permission("treasury.gov.fine.view")
    @Async
    @Description("List your own fines")
    public void listSelf(@Sender ServerPlayer sender) {
        listFines(sender, sender.getUUID(), sender.getGameProfile().getName());
    }

    @Route("list <player>")
    @Permission("treasury.gov.fine.view")
    @Async
    @Description("List fines for a player")
    public void listPlayer(@Sender ServerPlayer sender, @Arg("player") String targetName) {
        Optional<PlayerLookup.Known> found = PlayerLookup.resolve(targetName, playerDirectory);
        if (found.isEmpty()) {
            message.send(sender, "treasury.general.unknown-player");
            return;
        }
        listFines(sender, found.get().uuid(), found.get().name());
    }

    @Route("info <id>")
    @Permission("treasury.gov.fine.view")
    @Async
    @Description("View details of a fine")
    public void info(@Sender ServerPlayer sender, @Arg("id") long fineId) {
        GovernmentFine fine = govService.getFine(fineId);
        if (fine == null) {
            message.send(sender, "treasury.fine.not-found", "id", String.valueOf(fineId));
            return;
        }

        String playerName = resolveDebtorLabel(fine);
        String issuerName = resolvePlayerName(fine.getIssuedBy());
        String formattedAmount = accountService.formatAmount(fine.getAmount());
        String issuedDate = fine.getIssuedAt() != null ? DATE_FMT.format(fine.getIssuedAt()) : "—";

        message.send(sender, "treasury.fine.info",
                "id", String.valueOf(fineId), "player", playerName, "amount", formattedAmount);
        message.send(sender, "treasury.fine.info.detail",
                "reason", MiniMessageText.sanitize(fine.getReason()),
                "issuer", issuerName,
                "date", issuedDate);

        if (fine.isRevoked()) {
            String revokerName = fine.getRevokedBy() != null ? resolvePlayerName(fine.getRevokedBy()) : "—";
            String revokeDate = fine.getRevokedAt() != null ? DATE_FMT.format(fine.getRevokedAt()) : "—";
            message.send(sender, "treasury.fine.info.revoked", "revoker", revokerName, "revoke_date", revokeDate);
        }
    }

    private Account resolveGovAccount(String name, ServerPlayer sender) {
        Account account = accountService.getGovernmentAccountByName(name);
        if (account == null || account.isArchived()) {
            message.send(sender, "treasury.gov.not-found", "account", name);
            return null;
        }
        return account;
    }

    private boolean canFineFrom(ServerPlayer player, Account account) {
        return player.hasPermissions(2)
                || membershipService.canSpend(account.getAccountId(), player.getUUID());
    }

    private void listFines(ServerPlayer sender, UUID targetUuid, String targetName) {
        List<GovernmentFine> fines = govService.getPlayerFines(targetUuid);
        if (fines.isEmpty()) {
            message.send(sender, "treasury.fine.list.empty");
            return;
        }
        message.send(sender, "treasury.fine.list.header", "player", targetName);
        for (GovernmentFine fine : fines) {
            String formattedAmount = accountService.formatAmount(fine.getAmount());
            String date = fine.getIssuedAt() != null ? DATE_FMT.format(fine.getIssuedAt()) : "—";
            String revokedTag = fine.isRevoked() ? " <gray>[REVOKED]</gray>" : "";
            message.send(
                    sender,
                    "treasury.fine.list.entry",
                    "id", String.valueOf(fine.getFineId()),
                    "amount", formattedAmount,
                    "reason", MiniMessageText.sanitize(fine.getReason()),
                    "date", date,
                    "revoked_tag", revokedTag);
        }
    }

    private String resolvePlayerName(UUID uuid) {
        return PlayerLookup.nameOf(uuid, playerDirectory, CommandSenders.resolvePlayerName(uuid));
    }

    private String resolveDebtorLabel(GovernmentFine fine) {
        if (fine.getPlayerUuid() != null) {
            return resolvePlayerName(fine.getPlayerUuid());
        }
        if (fine.getDebtorAccountId() != null) {
            Account account = accountService.getAccountById(fine.getDebtorAccountId());
            if (account != null && account.getDisplayName() != null) {
                return account.getDisplayName();
            }
        }
        return "—";
    }
}
