package io.paradaux.business.commands;

import static org.mockito.Mockito.*;

import io.paradaux.business.Business;
import io.paradaux.business.threading.BusinessMessages;
import java.util.logging.Logger;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

class ReloadCommandTest implements io.paradaux.hibernia.testsupport.MinecraftTest {
    @Test
    void reloadFailureDoesNotExposeExceptionDetails() {
        Business business = mock(Business.class);
        BusinessMessages message = mock(BusinessMessages.class);
        CommandSourceStack sender = mock(CommandSourceStack.class);
        when(business.logger()).thenReturn(mock(Logger.class));
        doThrow(new RuntimeException("private configuration details"))
                .when(business)
                .reloadConfig();
        var command = new ReloadCommand(business, message, null, null);

        command.reload(sender);

        verify(message).send(sender, "business.admin.reload.failed", "error", "Could not reload configuration");
        verifyNoMoreInteractions(message);
    }
}
