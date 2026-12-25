package io.paradaux.treasuryapi.commands;

import com.google.inject.Inject;
import com.google.inject.Provider;
import io.paradaux.hibernia.framework.commander.HelpGenerator;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.hibernia.framework.platform.MinecraftText;
import io.paradaux.treasuryapi.TreasuryAPI;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

@Command({"treasuryapi"})
@Permission("treasuryapi.command")
public class TreasuryAPICommand implements CommandHandler {

    @Inject
    private TreasuryAPI plugin;

    @Inject
    private Message message;
    // Provider breaks the construction cycle: CommandManager injects the
    // Set<CommandHandler> (which includes this class), and HelpGenerator takes a
    // CommandManager — so @Inject-ing HelpGenerator directly is circular and Guice
    // can't proxy the concrete CommandManager. Mirrors the Treasury/Business pattern.
    @Inject
    private Provider<HelpGenerator> helpGenerator;

    @Inject
    private PersonalKeyHandler personalHandler;

    @Inject
    private BusinessKeyHandler businessHandler;

    @Inject
    private UiAccessHandler uiHandler;

    @Inject
    private GovernmentKeyHandler governmentHandler;

    // /treasuryapi — plugin info
    @Route("")
    @Description("Show TreasuryAPI plugin information")
    public void info(@Sender CommandSourceStack sender) {
        message.send(
                sender, "treasuryapi.info", "version", TreasuryAPI.VERSION);
    }

    // /treasuryapi help [page] — paginated, permission-filtered help built from the
    // registered routes (each carries its @Description), so it stays in sync with the
    // real commands instead of being hand-maintained.
    @Route("help [page]")
    @Description("Show command help")
    public void help(@Sender CommandSourceStack sender, @OptionalArg(value = "page", defaultValue = "1") int page) {
        MinecraftText.sendNow(sender, helpGenerator.get().render(sender, "treasuryapi", page));
    }

    // ---- Personal ----

    @Route("personal issue")
    @Permission("treasuryapi.personal.issue")
    @Async
    @Description("Issue an API key for your personal Treasury account")
    public void personalIssue(@Sender ServerPlayer sender) {
        personalHandler.doIssue(sender);
    }

    @Route("personal list")
    @Permission("treasuryapi.personal.list")
    @Async
    @Description("List personal API keys you have issued")
    public void personalList(@Sender ServerPlayer sender) {
        personalHandler.doList(sender);
    }

    @Route("personal reissue <keyId>")
    @Permission("treasuryapi.personal.reissue")
    @Async
    @Description("Reissue a personal API key (rotates the token, valid for another 180 days)")
    public void personalReissue(@Sender ServerPlayer sender, @Arg("keyId") int keyId) {
        personalHandler.doReissue(sender, keyId);
    }

    @Route("personal revoke <keyId>")
    @Permission("treasuryapi.personal.revoke")
    @Async
    @Description("Permanently revoke a personal API key")
    public void personalRevoke(@Sender ServerPlayer sender, @Arg("keyId") int keyId) {
        personalHandler.doRevoke(sender, keyId);
    }

    // ---- Business ----

    @Route("business issue <firmName>")
    @Permission("treasuryapi.business.issue")
    @Async
    @Description("Issue a business-scoped API key for an entire firm (proprietors only)")
    public void businessIssue(@Sender ServerPlayer sender, @Arg("firmName") String firmName) {
        businessHandler.doIssue(sender, firmName);
    }

    @Route("business issue <firmName> <accountId>")
    @Permission("treasuryapi.business.issue")
    @Async
    @Description("Issue an API key restricted to one business account (proprietors only)")
    public void businessIssueAccount(
            @Sender ServerPlayer sender, @Arg("firmName") String firmName, @Arg("accountId") int accountId) {
        businessHandler.doIssue(sender, firmName, accountId);
    }

    @Route("business list")
    @Permission("treasuryapi.business.list")
    @Async
    @Description("List business API keys you issued and those of firms you own")
    public void businessList(@Sender ServerPlayer sender) {
        businessHandler.doList(sender);
    }

    @Route("business list access")
    @Permission("treasuryapi.business.list")
    @Async
    @Description("List business API keys for firms you are employed at")
    public void businessListAccess(@Sender ServerPlayer sender) {
        businessHandler.doListAccess(sender);
    }

    @Route("business reissue <keyId>")
    @Permission("treasuryapi.business.reissue")
    @Async
    @Description("Reissue a business API key (rotates the token, valid for another 180 days)")
    public void businessReissue(@Sender ServerPlayer sender, @Arg("keyId") int keyId) {
        businessHandler.doReissue(sender, keyId);
    }

    @Route("business revoke <keyId>")
    @Permission("treasuryapi.business.revoke")
    @Async
    @Description("Permanently revoke a business API key")
    public void businessRevoke(@Sender ServerPlayer sender, @Arg("keyId") int keyId) {
        businessHandler.doRevoke(sender, keyId);
    }

    // ---- Government ----

    @Route("government issue <accountId>")
    @Permission("treasuryapi.government.issue")
    @Async
    @Description("Issue an API key restricted to one government account")
    public void governmentIssue(@Sender ServerPlayer sender, @Arg("accountId") int accountId) {
        governmentHandler.doIssue(sender, accountId);
    }

    @Route("government list")
    @Permission("treasuryapi.government.list")
    @Async
    @Description("List government API keys you have issued")
    public void governmentList(@Sender ServerPlayer sender) {
        governmentHandler.doList(sender);
    }

    @Route("government reissue <keyId>")
    @Permission("treasuryapi.government.issue")
    @Async
    @Description("Rotate your government API key, preserving its account scope")
    public void governmentReissue(@Sender ServerPlayer sender, @Arg("keyId") int keyId) {
        governmentHandler.doReissue(sender, keyId);
    }

    @Route("government revoke <keyId>")
    @Permission("treasuryapi.government.revoke")
    @Async
    @Description("Permanently revoke your government API key")
    public void governmentRevoke(@Sender ServerPlayer sender, @Arg("keyId") int keyId) {
        governmentHandler.doRevoke(sender, keyId);
    }

    // ---- Explorer UI access ----

    @Route("ui user add <role> <player>")
    @Permission("treasuryapi.ui.user")
    @Async
    @Description("Grant a configured explorer role to a player")
    public void uiUserAdd(@Sender CommandSourceStack sender, @Arg("role") String role, @Arg("player") String player) {
        uiHandler.doUserAdd(sender, role, player);
    }

    @Route("ui user remove <role> <player>")
    @Permission("treasuryapi.ui.user")
    @Async
    @Description("Revoke an explorer role from a player")
    public void uiUserRemove(@Sender CommandSourceStack sender, @Arg("role") String role, @Arg("player") String player) {
        uiHandler.doUserRemove(sender, role, player);
    }

    @Route("ui user list <player>")
    @Permission("treasuryapi.ui.user")
    @Async
    @Description("Show a player's explorer roles")
    public void uiUserList(@Sender CommandSourceStack sender, @Arg("player") String player) {
        uiHandler.doUserList(sender, player);
    }

    @Route("ui link <code>")
    @Permission("treasuryapi.ui.link")
    @Async
    @Description("Preview the web login a link code belongs to (links nothing)")
    public void uiLink(@Sender ServerPlayer sender, @Arg("code") String code) {
        uiHandler.doLink(sender, code, false);
    }

    @Route("ui link confirm <code>")
    @Permission("treasuryapi.ui.link")
    @Async
    @Description("Link your Minecraft account to the explorer login that generated the code")
    public void uiLinkConfirm(@Sender ServerPlayer sender, @Arg("code") String code) {
        uiHandler.doLink(sender, code, true);
    }

    @Route("ui resetpassword")
    @Permission("treasuryapi.ui.resetpassword")
    @Description("Open browser recovery for your linked web account")
    public void uiResetPassword(@Sender ServerPlayer sender) {
        uiHandler.doResetPassword(sender, false);
    }

    @Route("ui resetpassword confirm")
    @Permission("treasuryapi.ui.resetpassword")
    @Async
    @Description("Show browser recovery instructions (legacy alias)")
    public void uiResetPasswordConfirm(@Sender ServerPlayer sender) {
        uiHandler.doResetPassword(sender, true);
    }

    @Route("ui recover <code>")
    @Permission("treasuryapi.ui.resetpassword")
    @Description("Confirm a password recovery code from your own browser")
    public void uiRecover(@Sender ServerPlayer sender, @Arg("code") String code) {
        uiHandler.doRecover(sender, code, false);
    }

    @Route("ui recover confirm <code>")
    @Permission("treasuryapi.ui.resetpassword")
    @Async
    @Description("Allow your browser to replace your linked web account password")
    public void uiRecoverConfirm(@Sender ServerPlayer sender, @Arg("code") String code) {
        uiHandler.doRecover(sender, code, true);
    }

    @Route("ui sync")
    @Permission("treasuryapi.ui.sync")
    @Async
    @Description("Sync your explorer roles from your current in-game ranks")
    public void uiSync(@Sender ServerPlayer sender) {
        uiHandler.doSelfSync(sender);
    }
}
