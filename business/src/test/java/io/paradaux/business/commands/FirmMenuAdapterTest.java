package io.paradaux.business.commands;

import static org.mockito.Mockito.*;

import io.paradaux.hibernia.testsupport.MinecraftTest;
import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.commands.resolvers.FirmName;
import io.paradaux.business.platform.BusinessPermissions;
import io.paradaux.business.services.*;
import io.paradaux.business.threading.BusinessMessages;
import io.paradaux.business.threading.MainThreadAccess;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.FeatureFlagApi;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FirmMenuAdapterTest implements MinecraftTest {
    private final FirmService firms = mock(FirmService.class);
    private final FirmTransactionService transactions = mock(FirmTransactionService.class);
    private final FirmAccountService accounts = mock(FirmAccountService.class);
    private final FirmStaffService staff = mock(FirmStaffService.class);
    private final FirmPlayerService players = mock(FirmPlayerService.class);
    private final BusinessMessages feedback = mock(BusinessMessages.class);
    private final MainThreadAccess main = mock(MainThreadAccess.class);
    private final Message messages = mock(Message.class);
    private final ServerPlayer player = mock(ServerPlayer.class);
    private final MenuCommands menu = new MenuCommands(firms, transactions, accounts, staff, players,
            feedback, main, FeatureFlagApi.DISABLED, messages);

    @org.junit.jupiter.api.BeforeEach
    void setup() {
        when(main.read(any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
    }

    @Test
    void chooserSkipsArchivedFirmsAndRechecksListPermissionBeforeRendering() {
        var id = UUID.randomUUID();
        when(player.getUUID()).thenReturn(id);
        var active = firm(1, false);
        active.setProprietorUuid("active");
        when(firms.listOwnedOrMemberFirms(id)).thenReturn(List.of(firm(2, true), active));
        try (var grants = mockStatic(BusinessPermissions.class)) {
            grants.when(() -> BusinessPermissions.has(player, "business.menu")).thenReturn(true);
            grants.when(() -> BusinessPermissions.has(player, "business.list")).thenReturn(true, false);
            menu.menu(player);
            verify(players).findByUuid("active");
            verifyNoMoreInteractions(players);
            runQueued();
            verifyNoInteractions(messages);
        }
    }

    @Test
    void missingInfoGrantDoesNotLoadFirmDetails() {
        when(firms.getFirmByNameOrId("Acme")).thenReturn(firm(7, false));
        try (var grants = mockStatic(BusinessPermissions.class)) {
            menu.menu(player, new FirmName("Acme"));
            verify(feedback).send(player, "business.general.no-permission");
            verifyNoInteractions(transactions, accounts, staff);
            verify(main, never()).execute(any());
        }
    }

    @Test
    void accountAndStaffAccessAreIndependentOfFinanceAndInfoIsRechecked() {
        when(firms.getFirmByNameOrId("Acme")).thenReturn(firm(7, false));
        try (var grants = mockStatic(BusinessPermissions.class)) {
            grants.when(() -> BusinessPermissions.has(player, "business.menu")).thenReturn(true);
            grants.when(() -> BusinessPermissions.has(player, "business.info")).thenReturn(true, false);
            grants.when(() -> BusinessPermissions.has(player, "business.account.list")).thenReturn(true);
            grants.when(() -> BusinessPermissions.has(player, "business.staff.list")).thenReturn(true);
            menu.menu(player, new FirmName("Acme"));
            verify(accounts).listAccounts(7);
            verify(staff).getCurrentEmployees(7);
            verifyNoInteractions(transactions);
            runQueued();
            verifyNoInteractions(messages);
        }
    }

    private void runQueued() {
        var task = ArgumentCaptor.forClass(Runnable.class);
        verify(main).execute(task.capture());
        task.getValue().run();
    }

    private Firm firm(int id, boolean archived) {
        var firm = new Firm();
        firm.setFirmId(id);
        firm.setDisplayName("Firm " + id);
        firm.setProprietorUuid("owner-uuid");
        firm.setArchived(archived);
        return firm;
    }
}
