package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import io.paradaux.hibernia.framework.commander.annotations.*;
import io.paradaux.hibernia.framework.commander.spi.CommandHandler;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.hibernia.framework.platform.MinecraftText;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.events.TaxCycleBusEvent;
import io.paradaux.treasury.internal.model.config.TaxCycleConfiguration;
import io.paradaux.treasury.internal.model.tax.TaxCycleReport;
import io.paradaux.treasury.model.tax.TaxCycleType;
import io.paradaux.treasury.services.AdminConfirmationService;
import io.paradaux.treasury.services.TaxCycleRegistry;
import io.paradaux.treasury.services.TaxWebhookService;
import net.kyori.adventure.text.Component;
import net.minecraft.commands.CommandSourceStack;
import net.neoforged.neoforge.common.NeoForge;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Admin command for inspecting tax cycle status and triggering cycles for testing:
 * {@code /tax status}, {@code /tax trigger <cycle>}. Requires {@code treasury.admin.tax}.
 */
@Command({"tax"})
@Permission("treasury.admin.tax")
public class TaxCommand implements CommandHandler {

    private static final DateTimeFormatter FIRE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final TaxApi taxApi;
    private final TaxCycleRegistry cycleRegistry;
    private final TaxCycleConfiguration cycleConfig;
    private final TaxWebhookService webhookService;
    private final Message message;
    private final AdminConfirmationService confirmations;

    @Inject
    public TaxCommand(
            TaxApi taxApi,
            TaxCycleRegistry cycleRegistry,
            TaxCycleConfiguration cycleConfig,
            TaxWebhookService webhookService,
            Message message,
            AdminConfirmationService confirmations) {
        this.taxApi = taxApi;
        this.cycleRegistry = cycleRegistry;
        this.cycleConfig = cycleConfig;
        this.webhookService = webhookService;
        this.message = message;
        this.confirmations = confirmations;
    }

    @Route("")
    @Description("Show /tax help")
    public void root(@Sender CommandSourceStack sender) {
        message.send(sender, "treasury.help.tax");
    }

    @Route("help")
    @Description("Show /tax help")
    public void help(@Sender CommandSourceStack sender) {
        message.send(sender, "treasury.help.tax");
    }

    @Route("status")
    @Async
    @Description("Show all tax cycle configuration and registered plugin integrations")
    public void status(@Sender CommandSourceStack sender) {
        message.send(sender, "treasury.tax.status.header");
        MinecraftText.sendNow(sender, Component.empty());

        message.send(
                sender,
                "treasury.tax.status.default-account",
                "name",
                taxApi.getDefaultTaxAccountName(),
                "id",
                taxApi.getDefaultTaxAccountId());
        MinecraftText.sendNow(sender, Component.empty());

        message.send(sender, "treasury.tax.status.cycles-header");
        Set<String> allRegistered = new LinkedHashSet<>();
        for (TaxCycleType type : TaxCycleType.values()) {
            message.send(
                    sender,
                    "treasury.tax.status.cycle-row",
                    "type", type.name(),
                    "status", Message.rich(taxApi.isCycleEnabled(type) ? "<green>enabled</green>" : "<red>disabled</red>"),
                    "schedule", formatScheduleHint(type),
                    "next", Message.rich(formatNextFire(taxApi.getNextFireTime(type))));

            Set<String> registered = taxApi.getCycleParticipants(type);
            allRegistered.addAll(registered);
            if (!registered.isEmpty()) {
                message.send(
                        sender,
                        "treasury.tax.status.cycle-plugins",
                        "plugins",
                        Message.rich(String.join("<gray>, </#6f6fff><#6f6fff>", registered)));
            } else {
                message.send(sender, "treasury.tax.status.cycle-plugins-none");
            }
        }

        MinecraftText.sendNow(sender, Component.empty());
        if (allRegistered.isEmpty()) {
            message.send(sender, "treasury.tax.status.no-listeners");
        }
    }

    @Route("trigger <cycle>")
    @Async
    @Description("Immediately fire a tax cycle event (asks for confirmation; admin only)")
    public void trigger(@Sender CommandSourceStack sender, @Arg("cycle") String cycleArg) {
        doTrigger(sender, cycleArg, false);
    }

    @Route("trigger <cycle> confirm")
    @Async
    @Description("Confirm firing a tax cycle event")
    public void triggerConfirm(@Sender CommandSourceStack sender, @Arg("cycle") String cycleArg) {
        doTrigger(sender, cycleArg, true);
    }

    private void doTrigger(CommandSourceStack sender, String cycleArg, boolean confirmed) {
        TaxCycleType cycleType;
        try {
            cycleType = TaxCycleType.valueOf(cycleArg.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            message.send(sender, "treasury.tax.unknown-cycle", "cycle", cycleArg);
            return;
        }

        String cycleName = cycleType.name().toLowerCase(Locale.ROOT);
        if (!AdminConfirmations.confirmed(
                confirmations, sender, CommandSenders.actorOf(sender), "tax trigger " + cycleName, confirmed)) {
            message.send(
                    sender,
                    confirmed ? "treasury.admin.confirm.expired" : "treasury.tax.trigger.confirm",
                    "cycle",
                    cycleName,
                    "command",
                    "/tax trigger " + cycleName + " confirm",
                    "seconds",
                    AdminConfirmationService.TTL_SECONDS);
            return;
        }

        Instant periodStart = Instant.now();
        String triggeredBy = sender.getTextName();

        message.send(
                sender,
                "treasury.tax.trigger.firing",
                "cycle", cycleType.name().toLowerCase(Locale.ROOT),
                "start", periodStart);
        message.send(sender, "treasury.tax.trigger.dedup-note");

        cycleRegistry.startSession(cycleType, periodStart, true, triggeredBy);
        NeoForge.EVENT_BUS.post(new TaxCycleBusEvent(cycleType, periodStart, taxApi));
        TaxCycleReport report = cycleRegistry.endSession();
        if (report != null) webhookService.sendCycleReport(report);

        if (report != null) {
            message.send(
                    sender,
                    "treasury.tax.trigger.done-report",
                    "collected", report.collectedCount(),
                    "skipped", report.skippedCount(),
                    "failed", report.failedCount());
        } else {
            message.send(sender, "treasury.tax.trigger.done");
        }
    }

    private String formatNextFire(Optional<Instant> nextFire) {
        if (nextFire.isEmpty()) return "<gray>—</gray>";
        Instant next = nextFire.get();
        long secs = Duration.between(Instant.now(), next).getSeconds();
        String rel = secs <= 0 ? "imminent" : formatDuration(secs);
        return "<gray>next: <white>" + FIRE_FMT.format(next) + " <gray>(" + rel + ")";
    }

    private String formatDuration(long totalSeconds) {
        long days = totalSeconds / 86400;
        long hours = (totalSeconds % 86400) / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        if (days > 0) return days + "d " + hours + "h";
        if (hours > 0) return hours + "h " + minutes + "m";
        return minutes + "m";
    }

    private String formatScheduleHint(TaxCycleType type) {
        return switch (type) {
            case DAILY -> "daily @ " + cycleConfig.getDailyHour() + ":00";
            case WEEKLY ->
                "weekly " + dayName(cycleConfig.getWeeklyDayOfWeek()) + " @ " + cycleConfig.getWeeklyHour() + ":00";
            case MONTHLY ->
                "monthly day-" + cycleConfig.getMonthlyDayOfMonth() + " @ " + cycleConfig.getMonthlyHour() + ":00";
        };
    }

    private static String dayName(int isoDayOfWeek) {
        return switch (isoDayOfWeek) {
            case 1 -> "Mon";
            case 2 -> "Tue";
            case 3 -> "Wed";
            case 4 -> "Thu";
            case 5 -> "Fri";
            case 6 -> "Sat";
            case 7 -> "Sun";
            default -> "day-" + isoDayOfWeek;
        };
    }
}
