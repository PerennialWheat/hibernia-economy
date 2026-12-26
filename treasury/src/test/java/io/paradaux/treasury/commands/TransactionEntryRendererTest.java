package io.paradaux.treasury.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.model.economy.TransactionEntry;
import io.paradaux.treasury.services.AccountService;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minecraft.commands.CommandSourceStack;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class TransactionEntryRendererTest {
    @TempDir
    Path directory;

    @Test
    void rendersSignedAmountsWithColorAndKeepsMemoLiteral() throws Exception {
        HiberniaMod plugin = mock(HiberniaMod.class);
        when(plugin.dataDirectory()).thenReturn(directory);
        when(plugin.openBundledResource(anyString()))
                .thenAnswer(inv -> getClass().getClassLoader().getResourceAsStream(inv.getArgument(0, String.class)));
        try (var input = getClass().getClassLoader().getResourceAsStream("messages.properties")) {
            Files.copy(input, directory.resolve("messages.properties"));
        }
        Message renderer = new Message(plugin, mock(HiberniaScheduler.class));
        AccountService accounts = mock(AccountService.class);
        when(accounts.formatAmount(new BigDecimal("15.00"))).thenReturn("$15.00");
        for (int sign : new int[] {1, -1}) {
            CommandSourceStack recipient = mock(CommandSourceStack.class);
            TransactionEntry entry = TransactionEntry.builder()
                    .txnId(42)
                    .amount(new BigDecimal("15.00").multiply(BigDecimal.valueOf(sign)))
                    .memo("<red>memo</red> {amount}")
                    .build();
            Message message = mock(Message.class);
            TransactionEntryRenderer.send(recipient, message, accounts, entry);
            String key = "treasury.transactions.entry";
            ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
            verify(message).send(eq(recipient), eq(key), args.capture());
            Component output = renderer.component(key, args.getValue());
            String signed = (sign > 0 ? "+" : "-") + "$15.00";
            assertThat(PlainTextComponentSerializer.plainText().serialize(output))
                    .isEqualTo("#42 " + signed + " - <red>memo</red> {amount} (—)");
            assertThat(hasColoredText(output, signed, sign > 0 ? NamedTextColor.GREEN : NamedTextColor.RED))
                    .isTrue();
        }
    }

    @Test
    void rendersCategoryWithoutChangingStoredMemo() {
        Message message = mock(Message.class);
        AccountService accounts = mock(AccountService.class);
        CommandSourceStack recipient = mock(CommandSourceStack.class);
        when(accounts.formatAmount(new BigDecimal("15.00"))).thenReturn("$15.00");
        TransactionEntry entry = TransactionEntry.builder()
                .txnId(42)
                .amount(new BigDecimal("15.00"))
                .memo("Lot 17")
                .pluginSystem("realty-auction")
                .build();
        TransactionEntryRenderer.send(recipient, message, accounts, entry);
        verify(message)
                .send(
                        recipient,
                        "treasury.transactions.entry",
                        "txn",
                        "42",
                        "amount",
                        Component.text("+$15.00", NamedTextColor.GREEN),
                        "memo",
                        "[AUCTION_PROCEEDS] Lot 17",
                        "time",
                        "—");
        assertThat(entry.getMemo()).isEqualTo("Lot 17");
    }

    private static boolean hasColoredText(Component component, String text, NamedTextColor color) {
        return (PlainTextComponentSerializer.plainText().serialize(component).equals(text)
                        && color.equals(component.color()))
                || component.children().stream().anyMatch(child -> hasColoredText(child, text, color));
    }
}
