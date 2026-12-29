package io.paradaux.treasuryapi.commands;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.hibernia.framework.platform.MinecraftText;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasuryapi.model.apps.Decision;
import io.paradaux.treasuryapi.model.apps.PendingGrant;
import io.paradaux.treasuryapi.services.DeveloperGrantService;
import io.paradaux.treasuryapi.services.PendingGrantCache;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.minecraft.server.level.ServerPlayer;

@Singleton
public class DeveloperAppHandler {

    // ServerPlayer-supplied names never go through MiniMessage. The message is parsed with
    // these markers, which are then swapped for plain text components.
    private static final String APP = "\u2063app\u2063";

    private static final String OWNER = "\u2063owner\u2063";
    private static final String ACCOUNT = "\u2063account\u2063";

    private final DeveloperGrantService grants;
    private final PendingGrantCache cache;
    private final Message message;
    private final HiberniaScheduler scheduler;

    @Inject
    public DeveloperAppHandler(DeveloperGrantService grants, PendingGrantCache cache, Message message, HiberniaScheduler scheduler) {
        this.scheduler = scheduler;
        this.grants = grants;
        this.cache = cache;
        this.message = message;
    }

    public void doList(ServerPlayer sender) {
        if (!grants.available(sender.getUUID())) {
            message.send(sender, "treasuryapi.apps.unavailable");
            return;
        }
        List<PendingGrant> pending = grants.pending(sender.getUUID());
        cache.put(
                sender.getUUID(),
                pending.stream().map(PendingGrant::getPublicId).toList());
        if (pending.isEmpty()) {
            message.send(sender, "treasuryapi.apps.list.empty");
            return;
        }
        message.send(sender, "treasuryapi.apps.list.header", "count", String.valueOf(pending.size()));
        for (PendingGrant grant : pending) {
            String account = grant.getAccountName() == null
                    ? "#" + grant.getAccountId()
                    : grant.getAccountName() + " (#" + grant.getAccountId() + ")";
            Component entry = message.component(
                    "treasuryapi.apps.list.entry",
                    "app",
                    APP,
                    "owner",
                    OWNER,
                    "account",
                    ACCOUNT,
                    "paymentLimit",
                    money(grant.getPaymentLimit()),
                    "dailyLimit",
                    money(grant.getDailyLimit()),
                    "expiry",
                    expiry(grant),
                    "grantId",
                    grant.getPublicId());
            send(sender,
                    plain(plain(plain(entry, APP, grant.getAppName()), OWNER, grant.getOwnerName()), ACCOUNT, account));
        }
    }

    public void doConfirm(ServerPlayer sender, String grantId) {
        report(sender, grantId, grants.confirm(sender.getUUID(), grantId));
    }

    public void doDecline(ServerPlayer sender, String grantId) {
        report(sender, grantId, grants.decline(sender.getUUID(), grantId));
    }

    private void report(ServerPlayer sender, String grantId, Decision decision) {
        if (decision.outcome() != Decision.Outcome.UNAVAILABLE) {
            cache.forget(sender.getUUID(), grantId);
        }
        String key = switch (decision.outcome()) {
            case CONFIRMED -> "treasuryapi.apps.confirmed";
            case DECLINED -> "treasuryapi.apps.declined";
            case UNAVAILABLE -> "treasuryapi.apps.unavailable";
            case NOT_FOUND -> "treasuryapi.apps.not-found";
            case ALREADY_CONFIRMED -> "treasuryapi.apps.already-confirmed";
            case ALREADY_DECLINED -> "treasuryapi.apps.already-declined";
            case CLOSED -> "treasuryapi.apps.closed";
            case EXPIRED -> "treasuryapi.apps.expired";
            case APP_UNAVAILABLE -> "treasuryapi.apps.app-unavailable";
            case ACCOUNT_UNAVAILABLE -> "treasuryapi.apps.account-unavailable";
        };
        Component reply = message.component(key, Map.of("app", APP));
        send(sender, plain(reply, APP, decision.appName()));
    }

    private void send(ServerPlayer sender, Component component) {
        scheduler.runSync(() -> {
            if (!sender.hasDisconnected()) MinecraftText.sendNow(sender, component);
        });
    }

    /** Replaces a marker with untrusted text, shown exactly as written minus formatting codes. */
    private static Component plain(Component component, String marker, String value) {
        String text = value == null ? "?" : value.replaceAll("[\\p{Cc}\u00a7]", "");
        return component.replaceText(replace -> replace.matchLiteral(marker).replacement(Component.text(text)));
    }

    private String money(BigDecimal amount) {
        return amount == null
                ? message.format("treasuryapi.apps.no-limit")
                : String.format(java.util.Locale.ROOT, "$%,.2f", amount);
    }

    private String expiry(PendingGrant grant) {
        return grant.getExpiresAt() == null
                ? message.format("treasuryapi.apps.no-expiry")
                : grant.getExpiresAt().toLocalDate().toString();
    }
}
