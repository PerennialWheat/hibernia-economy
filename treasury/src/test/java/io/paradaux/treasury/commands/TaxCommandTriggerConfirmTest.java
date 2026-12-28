package io.paradaux.treasury.commands;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.internal.model.config.TaxCycleConfiguration;
import io.paradaux.treasury.model.tax.TaxCycleType;
import io.paradaux.treasury.services.TaxCycleRegistry;
import io.paradaux.treasury.services.TaxWebhookService;
import io.paradaux.treasury.services.impl.AdminConfirmationServiceImpl;
import java.time.Instant;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** ADT-300: /tax trigger previews first and only fires on a confirmed repeat. */
class TaxCommandTriggerConfirmTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    private TaxCycleRegistry registry;
    private Message message;
    private TaxCommand command;

    @BeforeEach
    void setUp() {
        registry = mock(TaxCycleRegistry.class);
        message = mock(Message.class);
        command = new TaxCommand(
                mock(TaxApi.class),
                registry,
                mock(TaxCycleConfiguration.class),
                mock(TaxWebhookService.class),
                message,
                new AdminConfirmationServiceImpl());
    }

    private static CommandSourceStack admin() {
        var sender = mock(CommandSourceStack.class);
        when(sender.getTextName()).thenReturn("Admin");
        var player = mock(net.minecraft.server.level.ServerPlayer.class);
        when(sender.getPlayer()).thenReturn(player);
        when(player.getUUID()).thenReturn(UUID.randomUUID());
        return sender;
    }

    @Test
    void firstRunOnlyPreviews() {
        CommandSourceStack admin = admin();

        command.trigger(admin, "weekly");

        verify(message).send(eq(admin), eq("treasury.tax.trigger.confirm"), any(Object[].class));
        verify(registry, never())
                .startSession(any(), any(Instant.class), org.mockito.ArgumentMatchers.anyBoolean(), any());
    }

    @Test
    void confirmedRepeatFires() {
        CommandSourceStack admin = admin();

        command.trigger(admin, "weekly");
        command.triggerConfirm(admin, "weekly");

        verify(registry).startSession(eq(TaxCycleType.WEEKLY), any(Instant.class), eq(true), eq("Admin"));
    }

    @Test
    void confirmWithoutAPreview_doesNotFire() {
        CommandSourceStack admin = admin();

        command.triggerConfirm(admin, "weekly");

        verify(message).send(eq(admin), eq("treasury.admin.confirm.expired"), any(Object[].class));
        verify(registry, never())
                .startSession(any(), any(Instant.class), org.mockito.ArgumentMatchers.anyBoolean(), any());
    }

    @Test
    void confirmForADifferentCycle_doesNotFire() {
        CommandSourceStack admin = admin();

        command.trigger(admin, "weekly");
        command.triggerConfirm(admin, "daily");

        verify(registry, never())
                .startSession(any(), any(Instant.class), org.mockito.ArgumentMatchers.anyBoolean(), any());
    }

    @Test
    void consoleConfirmFiresInOneCall() {
        CommandSourceStack console = mock(CommandSourceStack.class);
        when(console.getTextName()).thenReturn("CONSOLE");

        command.triggerConfirm(console, "daily");

        verify(registry).startSession(eq(TaxCycleType.DAILY), any(Instant.class), eq(true), eq("CONSOLE"));
    }
}
