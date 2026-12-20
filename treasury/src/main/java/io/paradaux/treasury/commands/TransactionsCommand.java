package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.model.Page;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.TransactionEntry;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.AuditService;
import io.paradaux.treasury.services.DataExportService;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import lombok.extern.slf4j.Slf4j;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

@Slf4j
@Command({"transactions", "txns"})
@Permission("treasury.transactions")
public class TransactionsCommand implements CommandHandler {

    private static final int PAGE_SIZE = 10;
    private static final int MAX_PAGE = 10_000;

    private final AccountService accountService;
    private final LedgerService ledgerService;
    private final DataExportService dataExportService;
    private final AuditService auditService;
    private final PlayerDirectoryService playerDirectory;
    private final Message message;

    @Inject
    public TransactionsCommand(AccountService accountService,
                               LedgerService ledgerService,
                               DataExportService dataExportService,
                               AuditService auditService,
                               PlayerDirectoryService playerDirectory,
                               Message message) {
        this.accountService = accountService;
        this.ledgerService = ledgerService;
        this.dataExportService = dataExportService;
        this.auditService = auditService;
        this.playerDirectory = playerDirectory;
        this.message = message;
    }

    @Route("help")
    @Description("Show /transactions help")
    public void help(@Sender ServerPlayer sender) {
        message.send(sender, "treasury.help.transactions");
    }

    @Route("")
    @Async
    @Description("View your transaction history")
    public void transactions(@Sender ServerPlayer sender) {
        showTransactions(sender, 1);
    }

    @Route("<page>")
    @Async
    @Description("View your transaction history")
    public void transactionsPage(@Sender ServerPlayer sender,
                                 @Arg("page") int page) {
        showTransactions(sender, page);
    }

    @Route("audit <target>")
    @Permission("treasury.transactions.audit")
    @Async
    @Description("View another player's transaction history (staff/DOC)")
    public void auditPlayer(@Sender ServerPlayer sender, @Arg("target") String target) {
        showPlayerAudit(sender, target, 1);
    }

    @Route("audit <target> <page>")
    @Permission("treasury.transactions.audit")
    @Async
    @Description("View another player's transaction history (staff/DOC)")
    public void auditPlayerPage(@Sender ServerPlayer sender,
                                @Arg("target") String target,
                                @Arg("page") int page) {
        showPlayerAudit(sender, target, page);
    }

    @Route("auditaccount <accountId>")
    @Permission("treasury.transactions.audit")
    @Async
    @Description("View any account's transaction history by id (staff/DOC)")
    public void auditAccount(@Sender ServerPlayer sender, @Arg("accountId") int accountId) {
        showAccountAudit(sender, accountId, 1);
    }

    @Route("auditaccount <accountId> <page>")
    @Permission("treasury.transactions.audit")
    @Async
    @Description("View any account's transaction history by id (staff/DOC)")
    public void auditAccountPage(@Sender ServerPlayer sender,
                                 @Arg("accountId") int accountId,
                                 @Arg("page") int page) {
        showAccountAudit(sender, accountId, page);
    }

    @Route("export")
    @Permission("treasury.transactions.export")
    @Async
    @Description("Export your transaction history as CSV")
    public void exportTransactions(@Sender ServerPlayer sender) {
        int accountId = accountService.getOrCreatePersonalAccountId(sender.getUUID());
        String url = dataExportService.exportTransactionsFor(accountId);
        message.send(sender, "treasury.transactions.export.success", "url", url);
    }

    @Route("export <accountId>")
    @Permission("treasury.transactions.export")
    @Async
    @Description("Export transaction history for an account you are a member of")
    public void exportTransactionsForAccount(@Sender ServerPlayer sender,
                                             @Arg("accountId") int accountId) {
        if (!accountService.hasAccountByAccountId(accountId)) {
            message.send(sender, "treasury.transactions.export.not-found");
            return;
        }
        if (!accountService.canAccessAccount(sender.getUUID(), accountId)) {
            message.send(sender, "treasury.transactions.export.no-access");
            return;
        }
        String url = dataExportService.exportTransactionsFor(accountId);
        message.send(sender, "treasury.transactions.export.success", "url", url);
    }

    private static int clampPage(int page) {
        if (page < 1) return 1;
        return Math.min(page, MAX_PAGE);
    }

    private void showTransactions(ServerPlayer sender, int page) {
        page = clampPage(page);
        int offset = (page - 1) * PAGE_SIZE;

        int accountId = accountService.getOrCreatePersonalAccountId(sender.getUUID());
        Page<TransactionEntry> result = ledgerService.getTransactionHistory(accountId, offset, PAGE_SIZE);

        if (result.items().isEmpty()) {
            message.send(sender, "treasury.transactions.empty");
            return;
        }

        message.send(sender, "treasury.transactions.header",
                "page", String.valueOf(result.pageNumber()),
                "pages", String.valueOf(result.totalPages()));

        sendEntries(sender, result);

        if (result.hasMore()) {
            message.send(sender, "treasury.transactions.footer",
                    "next", String.valueOf(page + 1));
        }
    }

    private void showPlayerAudit(ServerPlayer viewer, String targetName, int page) {
        Optional<PlayerLookup.Known> found = PlayerLookup.resolve(targetName, playerDirectory);
        if (found.isEmpty()) {
            message.send(viewer, "treasury.general.unknown-player");
            return;
        }
        PlayerLookup.Known target = found.get();
        Integer accountId = accountService.findPersonalAccountId(target.uuid());
        if (accountId == null) {
            message.send(viewer, "treasury.transactions.audit.no-account", "target", target.name());
            return;
        }
        renderAudit(viewer, accountId, page, target.name(), "/transactions audit " + target.name());
    }

    private void showAccountAudit(ServerPlayer viewer, int accountId, int page) {
        if (!accountService.hasAccountByAccountId(accountId)) {
            message.send(viewer, "treasury.transactions.audit.not-found");
            return;
        }
        Account account = accountService.getAccountById(accountId);
        String label = account != null && account.getDisplayName() != null
                ? account.getDisplayName() : ("#" + accountId);
        renderAudit(viewer, accountId, page, label, "/transactions auditaccount " + accountId);
    }

    private void renderAudit(ServerPlayer viewer, int accountId, int page, String subjectLabel, String navBase) {
        page = clampPage(page);
        int offset = (page - 1) * PAGE_SIZE;

        Page<TransactionEntry> result = ledgerService.getTransactionHistory(accountId, offset, PAGE_SIZE);

        String viewerName = viewer.getGameProfile().getName();
        log.info("{} audited transactions of {} (account #{}, page {})",
                viewerName, subjectLabel, accountId, page);
        auditService.recordTransactionAudit(viewer.getUUID(), viewerName, accountId, navBase, page);

        if (result.items().isEmpty()) {
            message.send(viewer, "treasury.transactions.audit.empty", "target", subjectLabel);
            return;
        }

        message.send(viewer, "treasury.transactions.audit.header",
                "target", subjectLabel,
                "page", String.valueOf(result.pageNumber()),
                "pages", String.valueOf(result.totalPages()));

        sendEntries(viewer, result);

        if (result.hasMore()) {
            message.send(viewer, "treasury.transactions.audit.footer",
                    "command", navBase + " " + (page + 1));
        }
    }

    private void sendEntries(ServerPlayer viewer, Page<TransactionEntry> result) {
        for (TransactionEntry entry : result.items()) {
            TransactionEntryRenderer.send(viewer, message, accountService, entry);
        }
    }
}
