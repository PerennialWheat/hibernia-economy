package io.paradaux.business.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.services.FirmService;
import io.paradaux.business.threading.BusinessMessages;
import io.paradaux.hibernia.framework.commander.annotations.Permission;
import io.paradaux.business.platform.BusinessPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.Test;

class FirmReleaseNameCommandTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    @Test
    void releaseRequiresDedicatedOpOnlyPermission() throws Exception {
        var method = FirmCommands.class.getMethod("adminReleaseName", CommandSourceStack.class, int.class);
        assertThat(method.getAnnotation(Permission.class).value()).isEqualTo("business.admin.releasename");
        var source = mock(CommandSourceStack.class);
        when(source.getPlayer()).thenReturn(mock(ServerPlayer.class));
        assertThat(BusinessPermissions.has(source, "business.admin.releasename")).isFalse();
        when(source.hasPermission(2)).thenReturn(true);
        assertThat(BusinessPermissions.has(source, "business.admin.releasename")).isTrue();

    }

    @Test
    void releaseUsesExactFirmIdAndReportsPreservedName() {
        FirmService firms = mock(FirmService.class);
        BusinessMessages message = mock(BusinessMessages.class);
        CommandSourceStack sender = mock(CommandSourceStack.class);
        Firm archived = new Firm();
        archived.setFirmId(42);
        archived.setDisplayName("Acme");
        when(firms.adminReleaseFirmName(42)).thenReturn(archived);
        var command = new FirmCommands(null, null, firms, null, null, null, message, null);
        command.adminReleaseName(sender, 42);
        verify(firms).adminReleaseFirmName(42);
        verifyNoMoreInteractions(firms);
        verify(message).send(sender, "business.firm.admin.releasename.success", "firm", "Acme", "id", 42);
    }
}
