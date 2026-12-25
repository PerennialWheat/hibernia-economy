package io.paradaux.business.commands;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.commands.resolvers.FirmName;
import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.internal.model.FirmPlayer;
import io.paradaux.business.services.FirmPlayerService;
import io.paradaux.business.services.FirmNotificationService;
import io.paradaux.business.services.FirmRequestService;
import io.paradaux.business.services.FirmService;
import io.paradaux.business.services.FirmStaffService;
import io.paradaux.business.threading.BusinessMessages;
import io.paradaux.business.threading.MainThreadAccess;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

@Singleton
@Command({"db", "democracybusiness", "business", "firm", "company"})
public class RequestCommands implements CommandHandler {

    private final FirmRequestService requests;
    private final FirmStaffService staff;
    private final FirmService firms;
    private final FirmNotificationService notifications;
    private final BusinessMessages message;
    private final MainThreadAccess mainThread;
    private final FirmPlayerService players;

    @Inject
    public RequestCommands(
            FirmRequestService requests,
            FirmStaffService staff,
            FirmService firms,
            FirmNotificationService notifications,
            BusinessMessages message,
            MainThreadAccess mainThread,
            FirmPlayerService players) {
        this.requests = requests;
        this.staff = staff;
        this.firms = firms;
        this.notifications = notifications;
        this.message = message;
        this.mainThread = mainThread;
        this.players = players;
    }

    @Route("offer <firm> <user>")
    @Route("hire <firm> <user>")
    @Permission("business.staff.offer")
    @Async
    @Description("Offer employment (5m to accept)")
    public void offer(@Sender ServerPlayer sender, @Arg("firm") FirmName firmRef, @Arg("user") FirmPlayer target) {
        String firm = firmRef.value();
        requests.offerEmployment(firm, target.getUniqueId(), sender.getUUID());
        message.send(sender, "business.staff.offer.sender", "target", displayName(target), "firm", firm);

        ServerPlayer onlineTarget = players.getPlayer(target);
        if (onlineTarget != null) {
            message.send(onlineTarget, "business.staff.offer.target", "firm", firm, "sender", sender.getGameProfile().getName());
        }

        message.send(
                staff.getOnlineEmployees(firm),
                "business.staff.other.staff-broadcast",
                "target",
                displayName(target),
                "sender",
                sender.getGameProfile().getName(),
                "firm",
                firm);
    }

    @Route("offer rescind <firm> <user>")
    @Permission("business.staff.offer.rescind")
    @Async
    @Description("Rescind employment offer")
    public void rescind(@Sender ServerPlayer sender, @Arg("firm") FirmName firmRef, @Arg("user") FirmPlayer target) {
        String firm = firmRef.value();
        requests.rescindEmploymentOffer(firm, target.getUniqueId(), sender.getUUID());

        message.send(sender, "business.staff.offer.rescinded.sender", "firm", firm, "target", displayName(target));

        ServerPlayer onlineTarget = players.getPlayer(target);
        if (onlineTarget != null) {
            message.send(
                    onlineTarget, "business.staff.offer.rescinded.target", "firm", firm, "sender", sender.getGameProfile().getName());
        }

        message.send(
                staff.getOnlineEmployees(firm),
                "business.staff.other.rescinded.staff-broadcast",
                "sender",
                sender.getGameProfile().getName(),
                "target",
                displayName(target),
                "firm",
                firm);
    }

    // ADT (offer-target-name-npe): OfflinePlayer.getName() is null for a UUID Bukkit
    // has never cached (a typo'd/never-joined target), which would NPE inside the
    // @Async handler after the invite was already persisted. Fall back to the UUID.
    private String displayName(FirmPlayer player) {
        String name = player.getCurrentName();
        return name != null ? name : String.valueOf(player.getUniqueId());
    }

    @Route("offer accept <firm>")
    @Permission("business.staff.offer.accept")
    @Async
    @Description("Accept a pending job offer")
    public void accept(@Sender ServerPlayer sender, @Arg("firm") FirmName firmRef) {
        String firm = firmRef.value();
        requests.acceptEmploymentOffer(firm, sender.getUUID(), sender.getUUID());
        message.send(sender, "business.staff.offer.accept", "firm", firm);
        // Notify the firm of the new hire, excluding the joiner (they got the
        // direct confirmation above) so they aren't told they joined themselves.
        Firm f = firms.getFirmByNameOrId(firm);
        if (f != null) {
            notifications.notifyFirmExcept(
                    f.getFirmId(),
                    sender.getUUID(),
                    "business.staff.offer.accept.staff-broadcast",
                    "sender",
                    sender.getGameProfile().getName(),
                    "firm",
                    f.getDisplayName());
        }
    }

    @Route("offer reject <firm>")
    @Permission("business.staff.offer.reject")
    @Async
    @Description("Reject a pending job offer")
    public void reject(@Sender ServerPlayer sender, @Arg("firm") FirmName firmRef) {
        String firm = firmRef.value();
        requests.rejectEmploymentOffer(firm, sender.getUUID(), sender.getUUID());
        message.send(sender, "business.staff.offer.reject", "firm", firm);
        message.send(
                staff.getOnlineEmployees(firm),
                "business.staff.offer.reject.staff-broadcast",
                "sender",
                sender.getGameProfile().getName(),
                "firm",
                firm);
    }

    // --------------------- TRANSFER PROPRIETORSHIP ---------------------

    @Route("transfer begin <firm> <user>")
    @Permission("business.transfer.begin")
    @Async
    @Description("Begin proprietorship transfer (click-to-confirm)")
    public void beginTransfer(@Sender ServerPlayer sender, @Arg("firm") FirmName firmRef, @Arg("user") FirmPlayer target) {
        String firm = firmRef.value();
        String code = requests.beginTransferProprietorship(firm, target.getUniqueId(), sender.getUUID());
        message.send(sender, "business.firm.transfer.begin", "firm", firm, "target", displayName(target), "code", code);
    }

    @Route("transfer confirm <firm> <user> <code>")
    @Permission("business.transfer.confirm")
    @Async
    @Description("Begin proprietorship transfer (click-to-confirm)")
    public void confirmTransfer(
            @Sender ServerPlayer sender,
            @Arg("firm") FirmName firmRef,
            @Arg("user") FirmPlayer target,
            @Arg("code") String code) {
        String firm = firmRef.value();
        if (requests.confirmTransferProprietorship(firm, target.getUniqueId(), code, sender.getUUID())) {
            message.send(sender, "business.firm.transfer.confirmed", "target", displayName(target));

            ServerPlayer onlineTarget = players.getPlayer(target);
            if (onlineTarget != null) {
                message.send(
                        onlineTarget,
                        "business.firm.transfer.offer",
                        "firm",
                        firm,
                        "sender",
                        sender.getGameProfile().getName(),
                        "target",
                        displayName(target));
                message.send(
                        staff.getOnlineEmployees(firm),
                        "business.firm.transfer.confirmed.staff-broadcast",
                        "sender",
                        sender.getGameProfile().getName(),
                        "firm",
                        firm,
                        "target",
                        displayName(target));
            }
        } else {
            message.send(sender, "business.firm.transfer.invalid-code");
        }
    }

    @Route("transfer cancel <firm> <user>")
    @Permission("business.transfer.cancel")
    @Async
    public void transferCancel(
            @Sender ServerPlayer sender, @Arg("firm") FirmName firmRef, @Arg("user") FirmPlayer target) {
        String firm = firmRef.value();
        requests.cancelTransferProprietorship(firm, target.getUniqueId(), sender.getUUID());

        message.send(sender, "business.firm.transfer.cancelled.sender", "firm", firm, "target", displayName(target));
        message.send(
                staff.getOnlineEmployees(firm),
                "business.firm.transfer.cancelled.staff-broadcast",
                "target",
                displayName(target),
                "firm",
                firm);
        ServerPlayer onlineTarget = players.getPlayer(target);
        if (onlineTarget != null) {
            message.send(
                    onlineTarget, "business.firm.transfer.cancelled.target", "firm", firm, "sender", sender.getGameProfile().getName());
        }
    }

    @Route("transfer complete <firm> <user>")
    @Permission("business.transfer.complete")
    @Async
    public void transferComplete(
            @Sender ServerPlayer sender, @Arg("firm") FirmName firmRef, @Arg("user") FirmPlayer target) {
        String firm = firmRef.value();
        var completion = requests.completeTransferProprietorship(firm, sender.getUUID());
        UUID previousProprietor = completion.previousProprietor();

        message.send(sender, "business.firm.transfer.completed.sender", "firm", firm);
        if (completion.revokedKeys() > 0) {
            message.send(
                    sender,
                    "business.firm.transfer.completed.keys-revoked",
                    "firm",
                    firm,
                    "count",
                    String.valueOf(completion.revokedKeys()));
        }
        message.send(previousProprietor, "business.firm.transfer.completed.old-owner", "firm", firm);
        message.send(
                staff.getOnlineEmployees(firm),
                "business.firm.transfer.completed.staff-broadcast",
                "target",
                displayName(target),
                "firm",
                firm);
    }

    @Route("transfer reject <firm> <user>")
    @Permission("business.transfer.reject")
    @Async
    public void transferReject(
            @Sender ServerPlayer sender, @Arg("firm") FirmName firmRef, @Arg("user") FirmPlayer target) {
        String firm = firmRef.value();
        UUID previousProprietor =
                requests.rejectTransferProprietorship(firm, sender.getUUID(), sender.getUUID());

        message.send(sender, "business.firm.transfer.rejected", "firm", firm);
        message.send(
                staff.getOnlineEmployees(firm),
                "business.firm.transfer.rejected.staff-broadcast",
                "target",
                displayName(target),
                "firm",
                firm);
        message.send(
                previousProprietor,
                "business.firm.transfer.rejected.old-owner",
                "target",
                displayName(target),
                "firm",
                firm);
    }
}
