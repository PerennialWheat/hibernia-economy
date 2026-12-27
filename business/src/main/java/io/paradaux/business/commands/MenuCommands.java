package io.paradaux.business.commands;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.commands.resolvers.FirmName;
import io.paradaux.business.menu.FirmChestMenu;
import io.paradaux.business.platform.BusinessPermissions;
import io.paradaux.business.services.*;
import io.paradaux.business.threading.BusinessMessages;
import io.paradaux.business.threading.MainThreadAccess;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.hibernia.framework.platform.MinecraftText;
import io.paradaux.treasury.api.FeatureFlagApi;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * Loads database-backed menu data off-thread; only opens the chest UI on the
 * server thread. NeoForge port of the Curator/Usher firm dashboard.
 */
@Singleton
@Command({"db", "democracybusiness", "business", "firm", "company"})
public final class MenuCommands implements CommandHandler {
    private final FirmService firms;
    private final FirmTransactionService transactions;
    private final FirmAccountService accounts;
    private final FirmStaffService staff;
    private final FirmPlayerService players;
    private final BusinessMessages message;
    private final MainThreadAccess mainThread;
    private final FeatureFlagApi flags;
    private final Message messages;

    @Inject
    public MenuCommands(
            FirmService firms,
            FirmTransactionService transactions,
            FirmAccountService accounts,
            FirmStaffService staff,
            FirmPlayerService players,
            BusinessMessages message,
            MainThreadAccess mainThread,
            FeatureFlagApi flags,
            Message messages) {
        this.firms = firms;
        this.transactions = transactions;
        this.accounts = accounts;
        this.staff = staff;
        this.players = players;
        this.message = message;
        this.mainThread = mainThread;
        this.flags = flags;
        this.messages = messages;
    }

    @Route("menu")
    @Permission("business.menu")
    @Description("Choose one of your firms to manage")
    @Async
    public void menu(@Sender ServerPlayer player) {
        if (!mainThread.read(() -> BusinessPermissions.has(player, "business.list"))) {
            message.send(player, "business.general.no-permission");
            return;
        }
        var choices = firms.listOwnedOrMemberFirms(player.getUUID()).stream()
                .filter(f -> !Boolean.TRUE.equals(f.getArchived()))
                .map(f -> new Choice(
                        f.getFirmId().toString(),
                        f.getDisplayName(),
                        players.findByUuid(f.getProprietorUuid())
                                .map(p -> p.getCurrentName())
                                .orElse(f.getProprietorUuid()),
                        f.getHqRegion()))
                .toList();
        mainThread.execute(() -> openChoices(player, new State(choices)));
    }

    @Route("menu <firm>")
    @Permission("business.menu")
    @Description("Open a firm's overview, staff, accounts and money actions")
    @Async
    public void menu(@Sender ServerPlayer player, @Arg("firm") FirmName ref) {
        var firm = firms.getFirmByNameOrId(ref.value());
        if (firm == null) {
            message.send(player, "business.firm.not-found", "firm", ref.value());
            return;
        }
        record Access(boolean info, boolean finance, boolean accounts, boolean staff) {}
        var access = mainThread.read(() -> new Access(
                BusinessPermissions.has(player, "business.info"),
                BusinessPermissions.has(player, "business.finance"),
                BusinessPermissions.has(player, "business.account.list"),
                BusinessPermissions.has(player, "business.staff.list")));
        if (!access.info()) {
            message.send(player, "business.general.no-permission");
            return;
        }
        String balance = access.finance()
                ? transactions.getFormattedAggregateBalance(firm.getFirmId())
                : "—";
        var accountLines = access.accounts()
                ? accounts.listAccounts(firm.getFirmId()).stream()
                        .map(a -> a.getAccountId() + " • " + a.getDisplayName()
                                + (a.getAccountId().equals(firm.getDefaultAccountId()) ? " ★" : ""))
                        .toList()
                : List.<String>of();
        var staffLines = access.staff()
                ? staff.getCurrentEmployees(firm.getFirmId()).stream()
                        .map(e -> players.findByUuid(e.getPlayerUuid())
                                        .map(p -> p.getCurrentName())
                                        .orElse(e.getPlayerUuid())
                                + " • " + e.getRoleName())
                        .toList()
                : List.<String>of();
        mainThread.execute(() -> openOverview(
                player,
                new State(firm.getFirmId(), firm.getDisplayName(), balance, accountLines, staffLines)));
    }

    private void openChoices(ServerPlayer player, State state) {
        if (player.hasDisconnected() || !BusinessPermissions.has(player, "business.menu")) return;
        if (!BusinessPermissions.has(player, "business.list")) return;
        FirmChestMenu menu = new FirmChestMenu(6, MinecraftText.toMinecraft(messages.component("business.menu.title")));
        menu.fill();
        for (int i = 0; i < state.choices().size() && i < 45; i++) {
            Choice choice = state.choices().get(i);
            var name = Component.literal(choice.name());
            List<Component> lore = List.of(
                    Component.literal("Owner: " + (choice.owner() == null ? "?" : choice.owner())),
                    Component.literal("HQ: " + (choice.headquarters() == null ? "—" : choice.headquarters())));
            menu.set(i, FirmChestMenu.named(Items.PAPER, name, lore), p -> dispatch(p, "firm menu " + choice.id()));
        }
        if (state.choices().isEmpty()) {
            menu.set(22, FirmChestMenu.named(Items.PAPER, MinecraftText.toMinecraft(
                    messages.component("business.menu.empty"))), null);
        }
        menu.set(49, FirmChestMenu.named(Items.BARRIER, MinecraftText.toMinecraft(
                messages.component("business.menu.close"))), p -> menu.close());
        menu.open(player);
    }

    private void openOverview(ServerPlayer player, State state) {
        if (player.hasDisconnected() || !BusinessPermissions.has(player, "business.menu")) return;
        if (!BusinessPermissions.has(player, "business.info")) return;
        Component title = MinecraftText.toMinecraft(
                messages.component("business.menu.overview", "firm", state.name()));
        FirmChestMenu menu = new FirmChestMenu(3, title);
        menu.fill();
        menu.set(4, FirmChestMenu.named(
                Items.GOLD_INGOT,
                MinecraftText.toMinecraft(messages.component(
                        "business.menu.balance",
                        "balance",
                        BusinessPermissions.has(player, "business.finance") ? state.balance() : "—"))), null);
        menu.set(11, FirmChestMenu.named(
                Items.GOLD_NUGGET,
                MinecraftText.toMinecraft(messages.component("business.menu.money")),
                List.of(Component.literal("/firm balance " + state.firmId()),
                        Component.literal("/firm deposit|withdraw|pay ..."))),
                p -> dispatch(p, "firm balance " + state.firmId()));
        menu.set(13, FirmChestMenu.named(
                Items.PLAYER_HEAD,
                MinecraftText.toMinecraft(messages.component("business.menu.staff"))),
                p -> openListing(p, state, "staff"));
        menu.set(15, FirmChestMenu.named(
                Items.CHEST,
                MinecraftText.toMinecraft(messages.component("business.menu.accounts"))),
                p -> openListing(p, state, "accounts"));
        menu.set(18, FirmChestMenu.named(
                Items.ARROW,
                MinecraftText.toMinecraft(messages.component("business.menu.firms"))),
                p -> dispatch(p, "firm menu"));
        menu.set(22, FirmChestMenu.named(
                Items.CLOCK,
                MinecraftText.toMinecraft(messages.component("business.menu.refresh"))),
                p -> dispatch(p, "firm menu " + state.firmId()));
        menu.set(26, FirmChestMenu.named(
                Items.BARRIER,
                MinecraftText.toMinecraft(messages.component("business.menu.close"))),
                p -> menu.close());
        if (flags.isEnabled("business.permissions.enabled")) {
            menu.set(20, FirmChestMenu.named(
                    Items.BOOK,
                    MinecraftText.toMinecraft(messages.component("business.menu.access"))),
                    p -> dispatch(p, "firm staff role list " + state.firmId()));
        }
        menu.open(player);
    }

    private void openListing(ServerPlayer player, State state, String screen) {
        if (player.hasDisconnected() || !BusinessPermissions.has(player, "business.menu")
                || !BusinessPermissions.has(player, "business.info")) return;
        boolean staffScreen = screen.equals("staff");
        Component title = MinecraftText.toMinecraft(messages.component(staffScreen ? "business.menu.staff" : "business.menu.accounts"));
        FirmChestMenu menu = new FirmChestMenu(6, title);
        menu.fill();
        List<String> lines = staffScreen ? state.staff() : state.accounts();
        String permission = staffScreen ? "business.staff.list" : "business.account.list";
        List<String> visible = BusinessPermissions.has(player, permission) ? lines : List.of();
        for (int i = 0; i < visible.size() && i < 45; i++) {
            menu.set(i, FirmChestMenu.named(
                    staffScreen ? Items.PLAYER_HEAD : Items.CHEST,
                    Component.literal(visible.get(i))), null);
        }
        if (visible.isEmpty()) {
            menu.set(22, FirmChestMenu.named(
                    Items.PAPER,
                    MinecraftText.toMinecraft(messages.component(BusinessPermissions.has(player, permission)
                            ? "business.menu.no-entries"
                            : "business.general.no-permission"))), null);
        }
        menu.set(45, FirmChestMenu.named(
                Items.ARROW,
                MinecraftText.toMinecraft(messages.component("business.menu.back"))),
                p -> dispatch(p, "firm menu " + state.firmId()));
        menu.set(49, FirmChestMenu.named(
                Items.WRITABLE_BOOK,
                MinecraftText.toMinecraft(messages.component("business.menu.manage"))),
                p -> dispatch(p, staffScreen
                        ? "firm staff list " + state.firmId()
                        : "firm account list " + state.firmId()));
        menu.open(player);
    }

    private static void dispatch(ServerPlayer player, String command) {
        if (player.hasDisconnected() || !BusinessPermissions.has(player, "business.menu")) return;
        player.closeContainer();
        player.server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), command);
    }

    public record Choice(String id, String name, String owner, String headquarters) {}

    public record State(
            List<Choice> choices,
            Integer firmId,
            String name,
            String balance,
            List<String> accounts,
            List<String> staff) {
        public State(List<Choice> choices) {
            this(choices, null, "", "", List.of(), List.of());
        }

        public State(Integer firmId, String name, String balance, List<String> accounts, List<String> staff) {
            this(List.of(), firmId, name, balance, accounts, staff);
        }
    }
}
