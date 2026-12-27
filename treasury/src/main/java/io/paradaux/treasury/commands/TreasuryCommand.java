package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import com.google.inject.Provider;
import io.paradaux.common.AmountInput;
import io.paradaux.hibernia.framework.commander.HelpGenerator;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.hibernia.framework.platform.MinecraftText;
import io.paradaux.treasury.Treasury;
import io.paradaux.treasury.api.ingest.IngestApi;
import io.paradaux.treasury.api.ingest.IngestProviders;
import io.paradaux.treasury.api.ingest.IngestReport;
import io.paradaux.treasury.internal.utils.TreasuryConstants;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.AuditService;
import io.paradaux.treasury.services.ConfigReloadService;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.services.MembershipService;
import lombok.extern.slf4j.Slf4j;
import net.minecraft.commands.CommandSourceStack;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Command({"treasury", "tr"})
@Permission("treasury.command")
public class TreasuryCommand implements CommandHandler {

    private final Treasury plugin;
    private final Message message;
    private final AccountService accountService;
    private final LedgerService ledgerService;
    private final MembershipService membershipService;
    private final AccountResolver accountResolver;
    private final ConfigReloadService configReloadService;
    private final AuditService auditService;
    // Provider breaks the construction cycle: CommandManager injects Set<CommandHandler>
    // (which includes this handler), so HelpGenerator (which injects CommandManager) must
    // be resolved lazily when /treasury help runs.
    private final Provider<HelpGenerator> helpGenerator;

    @Inject
    public TreasuryCommand(
            Treasury plugin,
            Message message,
            AccountService accountService,
            LedgerService ledgerService,
            MembershipService membershipService,
            AccountResolver accountResolver,
            ConfigReloadService configReloadService,
            AuditService auditService,
            Provider<HelpGenerator> helpGenerator) {
        this.plugin = plugin;
        this.message = message;
        this.accountService = accountService;
        this.ledgerService = ledgerService;
        this.membershipService = membershipService;
        this.accountResolver = accountResolver;
        this.configReloadService = configReloadService;
        this.auditService = auditService;
        this.helpGenerator = helpGenerator;
    }

    @Route("reload")
    @Permission("treasury.admin.reload")
    @Description("Admin: reload config.yml and messages.properties at runtime")
    public void reload(@Sender CommandSourceStack sender) {
        try {
            configReloadService.reloadAll();
        } catch (RuntimeException e) {
            log.warn("Config reload failed", e);
            message.send(sender, "treasury.admin.reload.failed", "error", "Could not reload configuration");
            return;
        }
        message.send(sender, "treasury.admin.reload.success");
    }

    @Route("")
    @Description("Show Treasury plugin information")
    public void info(@Sender CommandSourceStack sender) {
        message.send(sender, "treasury.info", "version", plugin.version());
    }

    @Route("help")
    @Description("Show Treasury help index")
    public void help(@Sender CommandSourceStack sender) {
        helpPage(sender, 1);
    }

    @Route("help <page>")
    @Description("Show a page of the Treasury help index")
    public void helpPage(@Sender CommandSourceStack sender, @Arg("page") int page) {
        MinecraftText.sendNow(sender, helpGenerator.get().render(sender, "treasury", page));
    }

    @Route("admin ingest <source>")
    @Permission("treasury.admin.ingest")
    @Async
    @Description("Ingest player + balance data from a legacy economy backend")
    public void adminIngest(@Sender CommandSourceStack sender, @Arg("source") String source) {
        String wanted = source.toLowerCase(Locale.ROOT);
        IngestApi target = IngestProviders.find(wanted).orElse(null);
        if (target == null) {
            message.send(sender, "treasury.admin.ingest.no-provider", "source", source);
            return;
        }
        message.send(sender, "treasury.admin.ingest.starting", "source", wanted);
        try {
            IngestReport report = target.ingest(wanted);
            message.send(
                    sender,
                    "treasury.admin.ingest.complete",
                    "created",
                    report.playersCreated(),
                    "skipped",
                    report.playersSkipped(),
                    "failed",
                    report.playersFailed(),
                    "scanned",
                    report.filesScanned(),
                    "total",
                    report.totalIngestedAmount(),
                    "millis",
                    report.durationMillis());
        } catch (Exception t) {
            log.error("Ingest from source '{}' failed", wanted, t);
            message.send(
                    sender,
                    "treasury.admin.ingest.failed",
                    "error",
                    "Import could not be completed. Check the server logs before retrying.");
        }
    }

    @Route("admin transfer <fromType> <from> <toType> <to> <amount>")
    @Permission("treasury.admin.transfer")
    @Async
    @Description("Admin transfer between any two accounts (player/government/business/account)")
    public void adminTransfer(
            @Sender CommandSourceStack sender,
            @Arg("fromType") String fromType,
            @Arg("from") String from,
            @Arg("toType") String toType,
            @Arg("to") String to,
            @Arg("amount") BigDecimal amount) {
        doAdminTransfer(sender, fromType, from, toType, to, amount, null);
    }

    @Route("admin transfer <fromType> <from> <toType> <to> <amount> <reason>")
    @Permission("treasury.admin.transfer")
    @Async
    @Description("Admin transfer between any two accounts with a reason")
    public void adminTransferReason(
            @Sender CommandSourceStack sender,
            @Arg("fromType") String fromType,
            @Arg("from") String from,
            @Arg("toType") String toType,
            @Arg("to") String to,
            @Arg("amount") BigDecimal amount,
            @GreedyArg("reason") String reason) {
        doAdminTransfer(sender, fromType, from, toType, to, amount, reason);
    }

    @Route("admin balance <type> <id>")
    @Permission("treasury.admin.inspect")
    @Async
    @Description("Show the balance of any account (player/government/business/account)")
    public void adminBalance(@Sender CommandSourceStack sender, @Arg("type") String type, @Arg("id") String id) {
        AccountResolver.Resolved r = accountResolver.resolve(sender, "target", type, id, false);
        if (r == null) return;
        BigDecimal balance = accountService.getBalanceReadOnly(r.accountId());
        message.send(
                sender, "treasury.admin.balance", "label", r.label(), "balance", accountService.formatAmount(balance));
    }

    @Route("admin info <type> <id>")
    @Permission("treasury.admin.inspect")
    @Async
    @Description("Dump account details (id, type, balance, flags, members) for debugging")
    public void adminInfo(@Sender CommandSourceStack sender, @Arg("type") String type, @Arg("id") String id) {
        AccountResolver.Resolved r = accountResolver.resolve(sender, "target", type, id, false);
        if (r == null) return;
        Account a = accountService.getAccountById(r.accountId());
        if (a == null) {
            message.send(sender, "treasury.admin.info.gone", "id", r.accountId());
            return;
        }
        BigDecimal balance = accountService.getBalanceReadOnly(a.getAccountId());
        message.send(sender, "treasury.admin.info.header", "label", r.label());
        message.send(
                sender,
                "treasury.admin.info.identity",
                "id",
                a.getAccountId(),
                "type",
                a.getAccountType(),
                "name",
                a.getDisplayName());
        message.send(sender, "treasury.admin.info.owner", "owner", a.getOwnerUuid());
        message.send(sender, "treasury.admin.info.balance", "balance", accountService.formatAmount(balance));
        message.send(
                sender,
                "treasury.admin.info.flags",
                "archived",
                a.isArchived(),
                "requiresAuth",
                a.isRequiresAuthorization(),
                "overdraft",
                a.isAllowOverdraft(),
                "creditLimit",
                a.getCreditLimit());
        message.send(
                sender,
                "treasury.admin.info.members",
                "members",
                membershipService.getMembers(a.getAccountId()).size(),
                "authorizers",
                membershipService.getAuthorizers(a.getAccountId()).size());
    }

    private void doAdminTransfer(
            CommandSourceStack sender,
            String fromType, String fromToken, String toType, String toToken,
            BigDecimal amount, String reason) {
        BigDecimal normalized = AmountInput.positive(amount).orElse(null);
        if (normalized == null) {
            message.send(sender, "treasury.admin.transfer.invalid-amount");
            return;
        }

        AccountResolver.Resolved from = accountResolver.resolve(sender, "from", fromType, fromToken, true);
        if (from == null) return;
        AccountResolver.Resolved to = accountResolver.resolve(sender, "to", toType, toToken, true);
        if (to == null) return;

        if (from.accountId() == to.accountId()) {
            message.send(sender, "treasury.admin.transfer.same-account", "label", from.label());
            return;
        }

        UUID initiator = CommandSenders.actorOf(sender);
        String memo =
                reason != null ? "Admin transfer: " + reason : "Admin transfer " + from.label() + " -> " + to.label();
        // No dedup key: identical admin transfers are separate operations (PAR-570).
        long txnId;
        try {
            txnId = ledgerService.adminTransfer(new TransferRequest(
                    from.accountId(),
                    to.accountId(),
                    normalized,
                    memo,
                    initiator,
                    null,
                    TreasuryConstants.TREASURY_PLUGIN_NAME,
                    null));
        } catch (IllegalStateException e) {
            BigDecimal balance = accountService.getBalanceReadOnly(from.accountId());
            message.send(
                    sender,
                    "treasury.admin.transfer.insufficient",
                    "from", from.label(),
                    "balance", accountService.formatAmount(balance));
            return;
        } catch (RuntimeException e) {
            log.warn("Admin transfer failed ({} -> {}, {})", from.label(), to.label(), normalized, e);
            message.send(
                    sender,
                    "treasury.admin.transfer.failed",
                    "error",
                    "An unexpected error occurred. Check the server logs before retrying.");
            return;
        }

        auditService.recordAdminTransfer(
                initiator, sender.getTextName(), from.accountId(), to.accountId(), normalized, memo, txnId);

        message.send(
                sender,
                "treasury.admin.transfer.success",
                "amount", accountService.formatAmount(normalized),
                "from", from.label(),
                "to", to.label());
    }
}
