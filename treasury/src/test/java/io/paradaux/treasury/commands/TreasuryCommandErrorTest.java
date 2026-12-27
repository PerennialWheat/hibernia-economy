package io.paradaux.treasury.commands;

import static org.mockito.Mockito.*;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.ingest.IngestApi;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.AuditService;
import io.paradaux.treasury.services.ConfigReloadService;
import io.paradaux.treasury.services.LedgerService;
import java.math.BigDecimal;
import java.sql.SQLIntegrityConstraintViolationException;
import io.paradaux.treasury.api.ingest.IngestProviders;
import java.util.Set;
import org.apache.ibatis.exceptions.PersistenceException;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

class TreasuryCommandErrorTest {
    @Test
    void ingestFailureDoesNotExposeExceptionTypeOrSqlDetails() {
        Message message = mock(Message.class);
        CommandSourceStack sender = mock(CommandSourceStack.class);
        IngestApi ingest = mock(IngestApi.class);
        when(ingest.supportedSources()).thenReturn(Set.of("legacy"));
        when(ingest.ingest("legacy")).thenThrow(new PersistenceException("private SQL details"));
        var command = new TreasuryCommand(null, message, null, null, null, null, null, null, null);

        IngestProviders.register(ingest);
        try {
            command.adminIngest(sender, "Legacy");
        } finally {
            IngestProviders.unregister(ingest);
        }

        verify(message).send(sender, "treasury.admin.ingest.starting", "source", "legacy");
        verify(message)
                .send(
                        sender,
                        "treasury.admin.ingest.failed",
                        "error",
                        "Import could not be completed. Check the server logs before retrying.");
        verifyNoMoreInteractions(message);
    }

    @Test
    void transferDatabaseFailureDoesNotExposeSqlDetails() {
        Message message = mock(Message.class);
        CommandSourceStack sender = mock(CommandSourceStack.class);
        LedgerService ledger = mock(LedgerService.class);
        AccountResolver resolver = mock(AccountResolver.class);
        when(resolver.resolve(sender, "from", "account", "1", true))
                .thenReturn(new AccountResolver.Resolved(1, "Source"));
        when(resolver.resolve(sender, "to", "account", "2", true))
                .thenReturn(new AccountResolver.Resolved(2, "Destination"));
        doThrow(new PersistenceException(
                        "SQL INSERT INTO ledger_postings: fk_post_account",
                        new SQLIntegrityConstraintViolationException("foreign key violation")))
                .when(ledger)
                .adminTransfer(any());
        var command = new TreasuryCommand(null, message, null, ledger, null, resolver, null, null, null);

        command.adminTransfer(sender, "account", "1", "account", "2", BigDecimal.TEN);

        verify(message)
                .send(
                        sender,
                        "treasury.admin.transfer.failed",
                        "error",
                        "An unexpected error occurred. Check the server logs before retrying.");
        verifyNoMoreInteractions(message);
    }

    @Test
    void reloadFailureDoesNotExposeExceptionDetails() {
        Message message = mock(Message.class);
        CommandSourceStack sender = mock(CommandSourceStack.class);
        ConfigReloadService reload = mock(ConfigReloadService.class);
        doThrow(new RuntimeException("private configuration details"))
                .when(reload)
                .reloadAll();
        var command = new TreasuryCommand(null, message, null, null, null, null, reload, null, null);

        command.reload(sender);

        verify(message).send(sender, "treasury.admin.reload.failed", "error", "Could not reload configuration");
        verifyNoMoreInteractions(message);
    }

    @Test
    void successfulAdminTransferIsAudited_andAFailedOneIsNot() {
        Message message = mock(Message.class);
        CommandSourceStack sender = mock(CommandSourceStack.class);
        when(sender.getTextName()).thenReturn("Admin");
        LedgerService ledger = mock(LedgerService.class);
        AuditService audit = mock(AuditService.class);
        AccountService accounts = mock(AccountService.class);
        AccountResolver resolver = mock(AccountResolver.class);
        when(resolver.resolve(sender, "from", "account", "1", true))
                .thenReturn(new AccountResolver.Resolved(1, "Source"));
        when(resolver.resolve(sender, "to", "account", "2", true))
                .thenReturn(new AccountResolver.Resolved(2, "Destination"));
        when(ledger.adminTransfer(any())).thenReturn(77L);
        var command = new TreasuryCommand(null, message, accounts, ledger, null, resolver, null, audit, null);

        command.adminTransfer(sender, "account", "1", "account", "2", BigDecimal.TEN);

        verify(audit)
                .recordAdminTransfer(
                        any(),
                        eq("Admin"),
                        eq(1),
                        eq(2),
                        eq(new BigDecimal("10.00")),
                        eq("Admin transfer Source -> Destination"),
                        eq(77L));

        reset(audit);
        when(ledger.adminTransfer(any())).thenThrow(new IllegalStateException("insufficient"));
        command.adminTransfer(sender, "account", "1", "account", "2", BigDecimal.TEN);
        verifyNoInteractions(audit);
    }
}
