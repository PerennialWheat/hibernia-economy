package io.github.md5sha256.realty.neoforge;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.RealtyConfig;
import io.github.md5sha256.realty.api.ActorContext;
import io.github.md5sha256.realty.api.DurationFormatter;
import io.github.md5sha256.realty.api.FeeLine;
import io.github.md5sha256.realty.api.FeeQuote;
import io.github.md5sha256.realty.api.Money;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.api.RegionState;
import io.github.md5sha256.realty.database.entity.FreeholdContractAuctionEntity;
import io.github.md5sha256.realty.database.entity.FreeholdContractBid;
import io.github.md5sha256.realty.database.entity.FreeholdContractEntity;
import io.github.md5sha256.realty.database.entity.HistoryEntry;
import io.github.md5sha256.realty.database.entity.InboundOfferView;
import io.github.md5sha256.realty.database.entity.LeaseholdContractEntity;
import io.github.md5sha256.realty.database.entity.OutboundOfferView;
import io.github.md5sha256.realty.database.entity.RealtyRegionEntity;
import io.github.md5sha256.realty.economy.PaymentResult;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The NeoForge {@code /realty} Brigadier command tree. Handlers run synchronously on the server
 * thread: WorldGuard/WorldEdit access and backend calls both happen inline, which is acceptable
 * for a test server. Economy transfers go through {@link EconomyService} (Treasury).
 */
public final class RealtyCommands {

    private static final Pattern DURATION_PART = Pattern.compile("(\\d+)([smhdw])");

    private final Realty realty;

    public RealtyCommands(@NotNull Realty realty) {
        this.realty = realty;
    }

    // ---------------------------------------------------------------------------------------------
    // Suggestions
    // ---------------------------------------------------------------------------------------------

    private static final SuggestionProvider<CommandSourceStack> REGION_SUGGESTIONS = (ctx, builder) -> {
        List<String> ids = new ArrayList<>();
        RealtyBackend backend = backendOrNull();
        if (backend != null) {
            try {
                for (RealtyBackend.RegionWithState region : backend.getAllRegionsWithState()) {
                    ids.add(region.region().worldGuardRegionId());
                }
            } catch (RuntimeException ignored) {
                // suggestions are best-effort
            }
        }
        return SharedSuggestionProvider.suggest(ids, builder);
    };

    private static final SuggestionProvider<CommandSourceStack> PLAYER_SUGGESTIONS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(Arrays.asList(ctx.getSource().getServer().getPlayerNames()), builder);

    private static final SuggestionProvider<CommandSourceStack> CATEGORY_SUGGESTIONS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("owned", "authority", "landlord", "rented"), builder);

    // ---------------------------------------------------------------------------------------------
    // Tree registration
    // ---------------------------------------------------------------------------------------------

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("realty")
                .executes(this::help)
                .then(Commands.literal("help").executes(this::help))
                .then(Commands.literal("version").executes(this::version))
                .then(Commands.literal("reload").executes(this::reload))
                .then(Commands.literal("info")
                        .executes(ctx -> info(ctx, null))
                        .then(regionArg().executes(ctx -> info(ctx, s(ctx, "region")))))
                .then(Commands.literal("list")
                        .executes(ctx -> list(ctx, null, 1))
                        .then(Commands.argument("category", StringArgumentType.word())
                                .suggests(CATEGORY_SUGGESTIONS)
                                .executes(ctx -> list(ctx, s(ctx, "category"), 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> list(ctx, s(ctx, "category"), i(ctx, "page"))))))
                .then(createNode(false))
                .then(createNode(true))
                .then(Commands.literal("delete")
                        .then(regionArg()
                                .executes(ctx -> deleteRegion(ctx, s(ctx, "region"), false))
                                .then(Commands.argument("includeworldguard", BoolArgumentType.bool())
                                        .executes(ctx -> deleteRegion(ctx, s(ctx, "region"),
                                                BoolArgumentType.getBool(ctx, "includeworldguard"))))))
                .then(Commands.literal("add")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> addMember(ctx, s(ctx, "player"), null))
                                .then(regionArg().executes(ctx -> addMember(ctx, s(ctx, "player"), s(ctx, "region"))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> removeMember(ctx, s(ctx, "player"), null))
                                .then(regionArg().executes(ctx -> removeMember(ctx, s(ctx, "player"), s(ctx, "region"))))))
                .then(Commands.literal("transfer")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> transferTitleHolder(ctx, s(ctx, "player"), null))
                                .then(regionArg().executes(ctx -> transferTitleHolder(ctx, s(ctx, "player"), s(ctx, "region"))))))
                .then(setNode())
                .then(unsetNode())
                .then(Commands.literal("buy")
                        .executes(ctx -> buy(ctx, null))
                        .then(regionArg().executes(ctx -> buy(ctx, s(ctx, "region")))))
                .then(Commands.literal("rent")
                        .executes(ctx -> rent(ctx, null))
                        .then(regionArg().executes(ctx -> rent(ctx, s(ctx, "region")))))
                .then(Commands.literal("unrent")
                        .executes(ctx -> unrent(ctx, null))
                        .then(regionArg().executes(ctx -> unrent(ctx, s(ctx, "region")))))
                .then(Commands.literal("extend")
                        .executes(ctx -> extend(ctx, null))
                        .then(regionArg().executes(ctx -> extend(ctx, s(ctx, "region")))))
                .then(offerNode())
                .then(auctionNode())
                .then(agentNode())
                .then(Commands.literal("teleport")
                        .then(regionArg().executes(ctx -> teleport(ctx, s(ctx, "region")))))
                .then(Commands.literal("search")
                        .then(Commands.argument("query", StringArgumentType.greedyString())
                                .executes(ctx -> search(ctx, s(ctx, "query")))))
                .then(Commands.literal("history")
                        .then(regionArg()
                                .executes(ctx -> history(ctx, s(ctx, "region"), 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> history(ctx, s(ctx, "region"), i(ctx, "page"))))));
        dispatcher.register(root);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> regionArg() {
        return Commands.argument("region", StringArgumentType.word()).suggests(REGION_SUGGESTIONS);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> idArg() {
        return Commands.argument("id", StringArgumentType.word()).suggests(REGION_SUGGESTIONS);
    }

    private LiteralArgumentBuilder<CommandSourceStack> createNode(boolean registerExisting) {
        String name = registerExisting ? "register" : "create";
        return Commands.literal(name)
                .then(Commands.literal("freehold")
                        .then(idArg()
                                .executes(ctx -> createFreehold(ctx, registerExisting, s(ctx, "id"), null, null))
                                .then(Commands.argument("price", DoubleArgumentType.doubleArg(0.01))
                                        .executes(ctx -> createFreehold(ctx, registerExisting, s(ctx, "id"),
                                                d(ctx, "price"), null))
                                        .then(Commands.argument("authority", StringArgumentType.word())
                                                .executes(ctx -> createFreehold(ctx, registerExisting, s(ctx, "id"),
                                                        d(ctx, "price"), s(ctx, "authority")))))))
                .then(Commands.literal("leasehold")
                        .then(idArg()
                                .executes(ctx -> createLeasehold(ctx, registerExisting, s(ctx, "id"),
                                        null, null, null, null))
                                .then(Commands.argument("price", DoubleArgumentType.doubleArg(0.01))
                                        .executes(ctx -> createLeasehold(ctx, registerExisting, s(ctx, "id"),
                                                d(ctx, "price"), null, null, null))
                                        .then(Commands.argument("duration", StringArgumentType.word())
                                                .executes(ctx -> createLeasehold(ctx, registerExisting, s(ctx, "id"),
                                                        d(ctx, "price"), s(ctx, "duration"), null, null))
                                                .then(Commands.argument("maxRenewals", IntegerArgumentType.integer(-1))
                                                        .executes(ctx -> createLeasehold(ctx, registerExisting,
                                                                s(ctx, "id"), d(ctx, "price"), s(ctx, "duration"),
                                                                i(ctx, "maxRenewals"), null))
                                                        .then(Commands.argument("landlord", StringArgumentType.word())
                                                                .executes(ctx -> createLeasehold(ctx, registerExisting,
                                                                        s(ctx, "id"), d(ctx, "price"),
                                                                        s(ctx, "duration"), i(ctx, "maxRenewals"),
                                                                        s(ctx, "landlord")))))))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> setNode() {
        return Commands.literal("set")
                .then(Commands.literal("price")
                        .then(idArg().then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> setPrice(ctx, s(ctx, "id"), d(ctx, "amount"))))))
                .then(Commands.literal("rent")
                        .then(idArg().then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> setPrice(ctx, s(ctx, "id"), d(ctx, "amount"))))))
                .then(Commands.literal("duration")
                        .then(idArg().then(Commands.argument("duration", StringArgumentType.word())
                                .executes(ctx -> setDuration(ctx, s(ctx, "id"), s(ctx, "duration"))))))
                .then(Commands.literal("max-renewals")
                        .then(idArg().then(Commands.argument("count", IntegerArgumentType.integer(-1))
                                .executes(ctx -> setMaxRenewals(ctx, s(ctx, "id"), i(ctx, "count"))))))
                .then(Commands.literal("maxextensions")
                        .then(idArg().then(Commands.argument("count", IntegerArgumentType.integer(-1))
                                .executes(ctx -> setMaxRenewals(ctx, s(ctx, "id"), i(ctx, "count"))))))
                .then(Commands.literal("tenant")
                        .then(idArg().then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> setTenant(ctx, s(ctx, "id"), s(ctx, "player"))))))
                .then(Commands.literal("authority")
                        .then(idArg().then(Commands.argument("party", StringArgumentType.word())
                                .executes(ctx -> setAuthority(ctx, s(ctx, "id"), s(ctx, "party"))))))
                .then(Commands.literal("titleholder")
                        .then(idArg().then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> setTitleHolder(ctx, s(ctx, "id"), s(ctx, "player"))))))
                .then(Commands.literal("landlord")
                        .then(idArg().then(Commands.argument("party", StringArgumentType.word())
                                .executes(ctx -> setLandlord(ctx, s(ctx, "id"), s(ctx, "party"))))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> unsetNode() {
        return Commands.literal("unset")
                .then(Commands.literal("price")
                        .then(idArg().executes(ctx -> unsetPrice(ctx, s(ctx, "id")))))
                .then(Commands.literal("rent")
                        .then(idArg().executes(ctx -> unsetPrice(ctx, s(ctx, "id")))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> offerNode() {
        return Commands.literal("offer")
                .then(Commands.literal("send")
                        .then(Commands.argument("price", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> offerSend(ctx, d(ctx, "price"), null))
                                .then(regionArg().executes(ctx -> offerSend(ctx, d(ctx, "price"), s(ctx, "region"))))))
                .then(Commands.literal("accept")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> offerAccept(ctx, s(ctx, "player"), null))
                                .then(regionArg().executes(ctx -> offerAccept(ctx, s(ctx, "player"), s(ctx, "region"))))))
                .then(Commands.literal("reject")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> offerReject(ctx, s(ctx, "player"), null))
                                .then(regionArg().executes(ctx -> offerReject(ctx, s(ctx, "player"), s(ctx, "region"))))))
                .then(Commands.literal("withdraw")
                        .executes(ctx -> offerWithdraw(ctx, null))
                        .then(regionArg().executes(ctx -> offerWithdraw(ctx, s(ctx, "region")))))
                .then(Commands.literal("pay")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> payInstalment(ctx, false, d(ctx, "amount"), null))
                                .then(regionArg().executes(ctx -> payInstalment(ctx, false, d(ctx, "amount"),
                                        s(ctx, "region"))))))
                .then(Commands.literal("toggle")
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> offerToggle(ctx, BoolArgumentType.getBool(ctx, "enabled"), null))
                                .then(regionArg().executes(ctx -> offerToggle(ctx,
                                        BoolArgumentType.getBool(ctx, "enabled"), s(ctx, "region"))))))
                .then(Commands.literal("list")
                        .executes(ctx -> offerList(ctx, null))
                        .then(regionArg().executes(ctx -> offerList(ctx, s(ctx, "region")))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> auctionNode() {
        return Commands.literal("auction")
                .then(Commands.literal("create")
                        .then(regionArg()
                                .executes(ctx -> auctionCreate(ctx, s(ctx, "region"), null, null, null, null))
                                .then(Commands.argument("bidDuration", StringArgumentType.word())
                                        .executes(ctx -> auctionCreate(ctx, s(ctx, "region"), s(ctx, "bidDuration"),
                                                null, null, null))
                                        .then(Commands.argument("paymentDuration", StringArgumentType.word())
                                                .executes(ctx -> auctionCreate(ctx, s(ctx, "region"),
                                                        s(ctx, "bidDuration"), s(ctx, "paymentDuration"), null, null))
                                                .then(Commands.argument("minBid", DoubleArgumentType.doubleArg(0.01))
                                                        .executes(ctx -> auctionCreate(ctx, s(ctx, "region"),
                                                                s(ctx, "bidDuration"), s(ctx, "paymentDuration"),
                                                                d(ctx, "minBid"), null))
                                                        .then(Commands.argument("minStep", DoubleArgumentType.doubleArg(0.01))
                                                                .executes(ctx -> auctionCreate(ctx, s(ctx, "region"),
                                                                        s(ctx, "bidDuration"),
                                                                        s(ctx, "paymentDuration"),
                                                                        d(ctx, "minBid"), d(ctx, "minStep")))))))))
                .then(Commands.literal("bid")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> auctionBid(ctx, d(ctx, "amount"), null))
                                .then(regionArg().executes(ctx -> auctionBid(ctx, d(ctx, "amount"), s(ctx, "region"))))))
                .then(Commands.literal("paybid")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> payInstalment(ctx, true, d(ctx, "amount"), null))
                                .then(regionArg().executes(ctx -> payInstalment(ctx, true, d(ctx, "amount"),
                                        s(ctx, "region"))))))
                .then(Commands.literal("cancel")
                        .executes(ctx -> auctionCancel(ctx, null))
                        .then(regionArg().executes(ctx -> auctionCancel(ctx, s(ctx, "region")))))
                .then(Commands.literal("list").executes(this::auctionList))
                .then(Commands.literal("info")
                        .executes(ctx -> auctionInfo(ctx, null))
                        .then(regionArg().executes(ctx -> auctionInfo(ctx, s(ctx, "region")))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> agentNode() {
        return Commands.literal("agent")
                .then(Commands.literal("invite")
                        .then(regionArg().then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> agentInvite(ctx, s(ctx, "region"), s(ctx, "player"))))))
                .then(Commands.literal("accept")
                        .executes(ctx -> agentAccept(ctx, null))
                        .then(regionArg().executes(ctx -> agentAccept(ctx, s(ctx, "region")))))
                .then(Commands.literal("reject")
                        .executes(ctx -> agentReject(ctx, null))
                        .then(regionArg().executes(ctx -> agentReject(ctx, s(ctx, "region")))))
                .then(Commands.literal("withdraw")
                        .then(regionArg().then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> agentWithdraw(ctx, s(ctx, "region"), s(ctx, "player"))))))
                .then(Commands.literal("remove")
                        .then(regionArg().then(Commands.argument("player", StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> agentRemove(ctx, s(ctx, "region"), s(ctx, "player"))))));
    }

    // ---------------------------------------------------------------------------------------------
    // Context helpers
    // ---------------------------------------------------------------------------------------------

    private static String s(CommandContext<CommandSourceStack> ctx, String name) {
        return StringArgumentType.getString(ctx, name);
    }

    private static double d(CommandContext<CommandSourceStack> ctx, String name) {
        return DoubleArgumentType.getDouble(ctx, name);
    }

    private static int i(CommandContext<CommandSourceStack> ctx, String name) {
        return IntegerArgumentType.getInteger(ctx, name);
    }

    private static @Nullable RealtyBackend backendOrNull() {
        Realty current = Realty.instance();
        if (current == null || !current.ready()) {
            return null;
        }
        return Realty.backend();
    }

    private @Nullable RealtyBackend backend(CommandSourceStack source) {
        if (!realty.ready()) {
            Permissions.error(source, "Realty's backend is not available. Check the server log and config/realty/config.yml, then run /realty reload.");
            return null;
        }
        return Realty.backend();
    }

    private @Nullable EconomyService economy(CommandSourceStack source) {
        EconomyService economy = realty.economy();
        if (economy == null || !economy.available()) {
            Permissions.error(source, "Treasury's economy API is not available.");
            return null;
        }
        return economy;
    }

    private static @Nullable ServerPlayer player(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            Permissions.error(source, "This command can only be used by a player.");
        }
        return player;
    }

    private @Nullable RegionOps.RegionRef resolveRegion(CommandSourceStack source, @Nullable String regionId,
                                                        boolean requireWorldGuard) {
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return null;
        }
        ServerPlayer player = source.getPlayer();
        if (regionId == null) {
            if (player == null) {
                Permissions.error(source, "Specify a region id when running this command from the console.");
                return null;
            }
            if (!RegionOps.worldGuardAvailable()) {
                Permissions.error(source, "WorldGuard is not installed; cannot find the region at your location.");
                return null;
            }
            RegionOps.RegionRef atPlayer = RegionOps.regionAt(player);
            if (atPlayer == null) {
                Permissions.error(source, "You are not standing in a WorldGuard region; specify a region id.");
                return null;
            }
            return atPlayer;
        }
        ServerLevel preferred = player != null ? player.serverLevel() : source.getLevel();
        RegionOps.RegionRef ref = RegionOps.findRegion(source.getServer(), preferred, regionId, backend);
        if (ref == null) {
            Permissions.error(source, "Unknown region '" + regionId + "' (not in WorldGuard or Realty).");
            return null;
        }
        if (requireWorldGuard && ref.bounds() == null) {
            Permissions.error(source, "Region '" + regionId + "' is registered in Realty but does not exist in WorldGuard.");
            return null;
        }
        return ref;
    }

    private ActorContext actor(CommandSourceStack source, RealtyBackend backend, RegionOps.RegionRef ref) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return ActorContext.console();
        }
        return ActorContextFactory.forRegion(player, Permissions.isAdmin(source), backend, ref.id(), ref.worldId());
    }

    private static Party sellerOf(@Nullable Party titleHolder, @NotNull Party authority) {
        return titleHolder != null ? titleHolder : authority;
    }

    private static String fmt(double amount) {
        return EconomyService.format(amount);
    }

    private static String fmtTime(@Nullable LocalDateTime time) {
        return time == null ? "N/A" : io.github.md5sha256.realty.api.DateTimeFormatters.DATE_TIME.format(time);
    }

    private static String fmtInstant(@Nullable java.time.Instant time) {
        return time == null ? "N/A" : io.github.md5sha256.realty.api.DateTimeFormatters.DATE_TIME.format(
                LocalDateTime.ofInstant(time, java.time.ZoneId.systemDefault()));
    }

    private static String stateName(@Nullable RegionState state) {
        return state == null ? "UNREGISTERED" : state.name();
    }

    private static long parseDurationSeconds(String raw) {
        String text = raw.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Duration is empty.");
        }
        if (text.chars().allMatch(Character::isDigit)) {
            long seconds = Long.parseLong(text);
            if (seconds <= 0) {
                throw new IllegalArgumentException("Duration must be positive.");
            }
            return seconds;
        }
        Matcher matcher = DURATION_PART.matcher(text);
        long total = 0;
        int matched = 0;
        while (matcher.find()) {
            matched += matcher.group().length();
            long value = Long.parseLong(matcher.group(1));
            long multiplier = switch (matcher.group(2)) {
                case "s" -> 1L;
                case "m" -> 60L;
                case "h" -> 3600L;
                case "d" -> 86400L;
                case "w" -> 604800L;
                default -> 0L;
            };
            total += value * multiplier;
        }
        if (matched != text.length() || total <= 0) {
            throw new IllegalArgumentException("Invalid duration '" + raw
                    + "' (use e.g. 30d, 12h, 30m, 3600s or plain seconds).");
        }
        return total;
    }

    private record Payment(Party to, double amount, String memo) {
    }

    // ---------------------------------------------------------------------------------------------
    // Basic commands
    // ---------------------------------------------------------------------------------------------

    private int help(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Permissions.info(source, "Realty " + Realty.VERSION + " - WorldGuard real estate (NeoForge port)");
        Permissions.info(source, "Info: /realty info [region] | list [owned|authority|landlord|rented] [page] | search <query> | history <region> [page] | teleport <region> | add|remove <player|group:name> [region] | transfer <player> [region]");
        Permissions.info(source, "Trade: /realty buy [region] | rent [region] | unrent [region] | extend [region]");
        Permissions.info(source, "Offers: /realty offer send <price> <region> | accept <player> <region> | reject <player> <region> | withdraw [region] | pay <amount> [region] | toggle <true|false> [region] | list [region]");
        Permissions.info(source, "Auctions: /realty auction create <region> [bidDuration] [paymentDuration] [minBid] [minStep] | bid <amount> [region] | paybid <amount> [region] | cancel [region] | list | info [region]");
        Permissions.info(source, "Agents: /realty agent invite <region> <player> | accept [region] | reject [region] | withdraw <region> <player> | remove <region> <player>");
        Permissions.info(source, "Admin: /realty create|register freehold|leasehold ... | delete <region> [includeworldguard] | set price|rent|duration|max-renewals|tenant|authority|titleholder|landlord <region> ... | unset price|rent <region> | reload | version");
        return 1;
    }

    private int version(CommandContext<CommandSourceStack> ctx) {
        Permissions.info(ctx.getSource(), "Realty " + Realty.VERSION + " (NeoForge 21.1.268, Java 21)");
        return 1;
    }

    private int reload(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.requireAdmin(source, "reload Realty")) {
            return 0;
        }
        String result = realty.reload();
        Permissions.info(source, result);
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Info / list / search / history
    // ---------------------------------------------------------------------------------------------

    private int info(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.RegionInfo info = backend.getRegionInfo(ref.id(), ref.worldId());
        RegionState state = backend.getRegionState(ref.id(), ref.worldId());
        boolean registered = backend.isRegistered(ref.id(), ref.worldId());
        Permissions.info(source, "=== Region '" + ref.id() + "' (world " + ref.level().dimension().location()
                + ", id " + ref.worldId() + ") ===");
        if (ref.bounds() != null) {
            WorldGuardBridge.RegionBounds b = ref.bounds();
            Permissions.info(source, "WorldGuard: (" + b.minX() + "," + b.minY() + "," + b.minZ() + ") to ("
                    + b.maxX() + "," + b.maxY() + "," + b.maxZ() + "), priority " + b.priority()
                    + (b.parentId() != null ? ", parent " + b.parentId() : ""));
        }
        if (!registered) {
            Permissions.info(source, "Realty: not registered" + (state == null ? "" : " (state " + state + ")"));
            return 1;
        }
        Permissions.info(source, "State: " + stateName(state));
        FreeholdContractEntity freehold = info.freehold();
        if (freehold != null) {
            Permissions.info(source, "Freehold: authority=" + realty.partyNames().display(freehold.authority())
                    + ", titleHolder=" + (freehold.titleHolderParty() == null ? "none"
                    : realty.partyNames().display(freehold.titleHolderParty()))
                    + ", price=" + (freehold.price() == null ? "not for sale" : fmt(freehold.price()))
                    + ", acceptingOffers=" + freehold.acceptingOffers()
                    + (info.lastSoldPrice() != null ? ", lastSold=" + fmt(info.lastSoldPrice()) : ""));
        }
        LeaseholdContractEntity lease = info.leasehold();
        if (lease != null) {
            Permissions.info(source, "Leasehold: landlord=" + realty.partyNames().display(lease.landlord())
                    + ", tenant=" + (lease.tenantId() == null ? "none" : realty.partyNames().playerName(lease.tenantId()))
                    + ", price=" + fmt(lease.price())
                    + ", period=" + DurationFormatter.format(Duration.ofSeconds(lease.durationSeconds()))
                    + ", acceptingTenants=" + lease.acceptingTenants());
            Permissions.info(source, "Lease dates: start=" + fmtTime(lease.startDate()) + ", end=" + fmtTime(lease.endDate())
                    + ", extensions=" + (lease.maxExtensions() == null ? "unlimited"
                    : (lease.currentMaxExtensions() == null ? 0 : lease.currentMaxExtensions()) + "/" + lease.maxExtensions())
                    + (lease.terminationEffectiveDate() != null ? ", terminating " + fmtTime(lease.terminationEffectiveDate())
                    + " by " + lease.terminatedByRole() : ""));
        }
        FreeholdContractAuctionEntity auction = info.auction();
        if (auction != null) {
            FreeholdContractBid highest = info.highestBid();
            Permissions.info(source, "Auction: auctioneer=" + realty.partyNames().playerName(auction.auctioneerId())
                    + ", minBid=" + fmt(auction.minBid()) + ", minStep=" + fmt(auction.minStep())
                    + ", highestBid=" + (highest == null ? "none"
                    : fmt(highest.bidAmount()) + " by " + realty.partyNames().display(highest.bidder())));
        }
        return 1;
    }

    private int list(CommandContext<CommandSourceStack> ctx, @Nullable String category, int page) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        int limit = 10;
        int safePage = Math.max(1, page);
        int offset = (safePage - 1) * limit;
        Party target = Party.personal(player.getUUID());
        String wanted = category == null ? null : category.toLowerCase(Locale.ROOT);
        if (wanted == null) {
            RealtyBackend.ListResult result = backend.listRegions(target, limit, offset);
            Permissions.info(source, "Your regions: owned=" + result.ownedCount() + ", authority=" + result.authorityCount()
                    + ", landlord=" + result.landlordCount() + ", rented=" + result.rentedCount()
                    + " (page " + safePage + ")");
            List<RealtyRegionEntity> shown = new ArrayList<>();
            shown.addAll(result.owned());
            shown.addAll(result.authority());
            shown.addAll(result.landlord());
            shown.addAll(result.rented());
            if (shown.isEmpty()) {
                Permissions.info(source, "No regions to show on this page.");
            }
            for (RealtyRegionEntity region : shown) {
                Permissions.info(source, describeRegion(backend, region));
            }
            return 1;
        }
        RealtyBackend.SingleCategoryResult result = switch (wanted) {
            case "owned" -> backend.listOwnedRegions(target, limit, offset);
            case "authority" -> backend.listAuthorityRegions(target, limit, offset);
            case "landlord" -> backend.listLandlordRegions(target, limit, offset);
            case "rented" -> backend.listRentedRegions(target, limit, offset);
            default -> null;
        };
        if (result == null) {
            Permissions.error(source, "Unknown list category '" + category + "'. Use owned, authority, landlord or rented.");
            return 0;
        }
        Permissions.info(source, "Regions (" + wanted + "): total " + result.totalCount() + ", page " + safePage);
        if (result.regions().isEmpty()) {
            Permissions.info(source, "No regions to show on this page.");
        }
        for (RealtyRegionEntity region : result.regions()) {
            Permissions.info(source, describeRegion(backend, region));
        }
        return 1;
    }

    private String describeRegion(RealtyBackend backend, RealtyRegionEntity region) {
        RegionState state;
        String price = "";
        try {
            state = backend.getRegionState(region.worldGuardRegionId(), region.worldId());
            String placeholderPrice = backend.getRegionPlaceholders(region.worldGuardRegionId(), region.worldId()).get("price");
            if (placeholderPrice != null && !placeholderPrice.isBlank()) {
                price = " price=" + placeholderPrice;
            }
        } catch (RuntimeException failure) {
            state = null;
        }
        return "- " + region.worldGuardRegionId() + " [" + stateName(state) + "]" + price + " (world " + region.worldId() + ")";
    }

    private int search(CommandContext<CommandSourceStack> ctx, String query) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            Permissions.error(source, "Provide a search query.");
            return 0;
        }
        int shown = 0;
        for (RealtyBackend.RegionWithState region : backend.getAllRegionsWithState()) {
            String id = region.region().worldGuardRegionId();
            String price = region.placeholders().getOrDefault("price", "");
            boolean matches = id.toLowerCase(Locale.ROOT).contains(needle)
                    || region.placeholders().values().stream().anyMatch(value -> value.toLowerCase(Locale.ROOT).contains(needle));
            if (!matches) {
                continue;
            }
            Permissions.info(source, "- " + id + " [" + region.state() + "]"
                    + (price.isBlank() ? "" : " price=" + price) + " (world " + region.region().worldId() + ")");
            shown++;
            if (shown >= 20) {
                Permissions.info(source, "... (more results not shown)");
                break;
            }
        }
        if (shown == 0) {
            Permissions.info(source, "No registered regions match '" + query.trim() + "'.");
        }
        return 1;
    }

    private int history(CommandContext<CommandSourceStack> ctx, String regionArg, int page) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        int limit = 10;
        int safePage = Math.max(1, page);
        RealtyBackend.HistoryResult result = backend.searchHistory(ref.id(), ref.worldId(), null, null, null,
                limit, (safePage - 1) * limit);
        if (result.entries().isEmpty()) {
            Permissions.info(source, "No history for region '" + ref.id() + "'"
                    + (result.totalCount() > 0 ? " on page " + safePage + " (total " + result.totalCount() + ")" : "") + ".");
            return 1;
        }
        Permissions.info(source, "History for '" + ref.id() + "' (total " + result.totalCount() + ", page " + safePage + ")");
        for (HistoryEntry entry : result.entries()) {
            if (entry instanceof HistoryEntry.Freehold freehold) {
                Permissions.info(source, "- " + fmtTime(freehold.eventTime()) + " " + freehold.eventType()
                        + " buyer=" + (freehold.buyer() == null ? "-" : realty.partyNames().display(freehold.buyer()))
                        + " price=" + fmt(freehold.price())
                        + " authority=" + realty.partyNames().display(freehold.authority()));
            } else if (entry instanceof HistoryEntry.Leasehold leasehold) {
                Permissions.info(source, "- " + fmtTime(leasehold.eventTime()) + " " + leasehold.eventType()
                        + " tenant=" + (leasehold.tenantId() == null ? "-" : realty.partyNames().playerName(leasehold.tenantId()))
                        + " price=" + (leasehold.price() == null ? "-" : fmt(leasehold.price()))
                        + " duration=" + (leasehold.durationSeconds() == null ? "-"
                        : DurationFormatter.format(Duration.ofSeconds(leasehold.durationSeconds())))
                        + " landlord=" + realty.partyNames().display(leasehold.landlord()));
            } else if (entry instanceof HistoryEntry.Agent agent) {
                Permissions.info(source, "- " + fmtTime(agent.eventTime()) + " " + agent.eventType()
                        + " agent=" + realty.partyNames().playerName(agent.agentId())
                        + " actor=" + realty.partyNames().playerName(agent.actorId()));
            }
        }
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Create / register / delete
    // ---------------------------------------------------------------------------------------------

    private int createFreehold(CommandContext<CommandSourceStack> ctx, boolean registerExisting, String id,
                               @Nullable Double price, @Nullable String authorityArg) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.requireAdmin(source, registerExisting ? "register freeholds" : "create freeholds")) {
            return 0;
        }
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        if (!RegionOps.worldGuardAvailable()) {
            Permissions.error(source, "WorldGuard is not installed; cannot create or register regions.");
            return 0;
        }
        if (!WorldGuardBridge.isValidId(id)) {
            Permissions.error(source, "Invalid WorldGuard region id '" + id + "'.");
            return 0;
        }
        ServerLevel level = player.serverLevel();
        UUID worldId = RegionOps.worldId(level);
        WorldGuardBridge.RegionBounds existing = WorldGuardBridge.region(level, id);
        boolean createdWorldGuard = false;
        if (registerExisting) {
            if (existing == null) {
                Permissions.error(source, "No WorldGuard region named '" + id + "' exists in " + level.dimension().location() + ".");
                return 0;
            }
        } else {
            if (existing != null) {
                Permissions.error(source, "A WorldGuard region named '" + id + "' already exists in this world. Use /realty register freehold " + id + " ... to register it.");
                return 0;
            }
            int[] box = selectionBox(player);
            try {
                boolean created = WorldGuardBridge.createCuboid(level, id, box[0], box[1], box[2], box[3], box[4], box[5]);
                if (!created) {
                    Permissions.error(source, "WorldGuard could not create region '" + id + "' (no region manager for this world?).");
                    return 0;
                }
                createdWorldGuard = true;
            } catch (Throwable failure) {
                Permissions.error(source, "WorldGuard failed to create region '" + id + "': " + failure.getMessage());
                return 0;
            }
        }
        Party authority;
        String configured = authorityArg != null ? authorityArg : realty.config().defaults().freeholdAuthority();
        try {
            authority = realty.partyNames().resolveParty(configured, backend);
        } catch (PartyNames.PartyResolutionException failure) {
            if (authorityArg != null) {
                rollbackCreatedWorldGuard(createdWorldGuard, level, id);
                Permissions.error(source, failure.getMessage());
                return 0;
            }
            authority = Party.personal(player.getUUID());
            Permissions.info(source, "Default authority '" + configured + "' could not be resolved (" + failure.getMessage()
                    + "); using you as the authority.");
        }
        boolean success;
        try {
            success = backend.createFreehold(id, worldId, price, authority, (Party) null);
        } catch (RuntimeException failure) {
            rollbackCreatedWorldGuard(createdWorldGuard, level, id);
            Permissions.error(source, "Could not register freehold: " + failure.getMessage());
            return 0;
        }
        if (!success) {
            rollbackCreatedWorldGuard(createdWorldGuard, level, id);
            Permissions.error(source, "Region '" + id + "' is already registered with a contract.");
            return 0;
        }
        Permissions.info(source, (registerExisting ? "Registered" : "Created and registered") + " freehold '" + id
                + "' in " + level.dimension().location() + " with authority " + realty.partyNames().display(authority)
                + (price != null ? ", price " + fmt(price) : " (no asking price; set one with /realty set price " + id + " <amount>)") + ".");
        return 1;
    }

    private int createLeasehold(CommandContext<CommandSourceStack> ctx, boolean registerExisting, String id,
                                @Nullable Double priceArg, @Nullable String durationArg,
                                @Nullable Integer maxRenewalsArg, @Nullable String landlordArg) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.requireAdmin(source, registerExisting ? "register leaseholds" : "create leaseholds")) {
            return 0;
        }
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        if (!RegionOps.worldGuardAvailable()) {
            Permissions.error(source, "WorldGuard is not installed; cannot create or register regions.");
            return 0;
        }
        if (!WorldGuardBridge.isValidId(id)) {
            Permissions.error(source, "Invalid WorldGuard region id '" + id + "'.");
            return 0;
        }
        RealtyConfig config = realty.config();
        double price = priceArg != null ? priceArg : config.defaults().leaseholdPrice();
        long durationSeconds;
        if (durationArg != null) {
            try {
                durationSeconds = parseDurationSeconds(durationArg);
            } catch (IllegalArgumentException failure) {
                Permissions.error(source, failure.getMessage());
                return 0;
            }
        } else {
            durationSeconds = config.defaults().leaseholdDurationSeconds();
        }
        int maxRenewals = maxRenewalsArg != null ? maxRenewalsArg : config.defaults().maxRenewals();
        if (price <= 0) {
            Permissions.error(source, "Leasehold price must be positive.");
            return 0;
        }
        if (durationSeconds <= 0) {
            Permissions.error(source, "Leasehold duration must be positive.");
            return 0;
        }
        if (maxRenewals < -1) {
            Permissions.error(source, "Max renewals must be -1 (unlimited) or greater.");
            return 0;
        }
        ServerLevel level = player.serverLevel();
        UUID worldId = RegionOps.worldId(level);
        WorldGuardBridge.RegionBounds existing = WorldGuardBridge.region(level, id);
        boolean createdWorldGuard = false;
        if (registerExisting) {
            if (existing == null) {
                Permissions.error(source, "No WorldGuard region named '" + id + "' exists in " + level.dimension().location() + ".");
                return 0;
            }
        } else {
            if (existing != null) {
                Permissions.error(source, "A WorldGuard region named '" + id + "' already exists in this world. Use /realty register leasehold " + id + " ... to register it.");
                return 0;
            }
            int[] box = selectionBox(player);
            try {
                boolean created = WorldGuardBridge.createCuboid(level, id, box[0], box[1], box[2], box[3], box[4], box[5]);
                if (!created) {
                    Permissions.error(source, "WorldGuard could not create region '" + id + "' (no region manager for this world?).");
                    return 0;
                }
                createdWorldGuard = true;
            } catch (Throwable failure) {
                Permissions.error(source, "WorldGuard failed to create region '" + id + "': " + failure.getMessage());
                return 0;
            }
        }
        Party landlord;
        String configured = landlordArg != null ? landlordArg : config.defaults().leaseholdLandlord();
        try {
            landlord = realty.partyNames().resolveParty(configured, backend);
        } catch (PartyNames.PartyResolutionException failure) {
            if (landlordArg != null) {
                rollbackCreatedWorldGuard(createdWorldGuard, level, id);
                Permissions.error(source, failure.getMessage());
                return 0;
            }
            landlord = Party.personal(player.getUUID());
            Permissions.info(source, "Default landlord '" + configured + "' could not be resolved (" + failure.getMessage()
                    + "); using you as the landlord.");
        }
        boolean success;
        try {
            success = backend.createLeasehold(id, worldId, price, durationSeconds, maxRenewals, landlord);
        } catch (RuntimeException failure) {
            rollbackCreatedWorldGuard(createdWorldGuard, level, id);
            Permissions.error(source, "Could not register leasehold: " + failure.getMessage());
            return 0;
        }
        if (!success) {
            rollbackCreatedWorldGuard(createdWorldGuard, level, id);
            Permissions.error(source, "Region '" + id + "' is already registered with a contract.");
            return 0;
        }
        Permissions.info(source, (registerExisting ? "Registered" : "Created and registered") + " leasehold '" + id
                + "' in " + level.dimension().location() + ": rent " + fmt(price) + " per "
                + DurationFormatter.format(Duration.ofSeconds(durationSeconds)) + ", max renewals "
                + (maxRenewals < 0 ? "unlimited" : maxRenewals) + ", landlord "
                + realty.partyNames().display(landlord) + ".");
        return 1;
    }

    /** WorldEdit selection when available, else a cube of the configured size around the player. */
    private int[] selectionBox(ServerPlayer player) {
        if (RegionOps.worldEditAvailable()) {
            try {
                WorldEditBridge.Selection selection = WorldEditBridge.selection(player);
                if (selection != null) {
                    return new int[]{selection.minX(), selection.minY(), selection.minZ(),
                            selection.maxX(), selection.maxY(), selection.maxZ()};
                }
            } catch (Throwable ignored) {
                // fall through to the fallback box
            }
        }
        int size = Math.max(1, realty.config().regions().fallbackBoxSize());
        int half = size / 2;
        BlockPos pos = player.blockPosition();
        int minX = pos.getX() - half;
        int minZ = pos.getZ() - half;
        int minY = Math.max(player.serverLevel().getMinBuildHeight(), pos.getY());
        int maxY = Math.min(player.serverLevel().getMaxBuildHeight() - 1, minY + size - 1);
        return new int[]{minX, minY, minZ, minX + size - 1, maxY, minZ + size - 1};
    }

    private void rollbackCreatedWorldGuard(boolean createdWorldGuard, ServerLevel level, String id) {
        if (!createdWorldGuard) {
            return;
        }
        try {
            WorldGuardBridge.remove(level, id);
        } catch (Throwable failure) {
            realty.logger().log(Level.WARNING, "Could not remove WorldGuard region '" + id + "' after failed registration", failure);
        }
    }

    private int deleteRegion(CommandContext<CommandSourceStack> ctx, String regionArg, boolean includeWorldGuard) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.requireAdmin(source, "delete regions")) {
            return 0;
        }
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        int deleted = backend.deleteRegion(ref.id(), ref.worldId());
        if (deleted <= 0) {
            Permissions.error(source, "Region '" + ref.id() + "' is not registered in Realty (nothing deleted).");
            return 0;
        }
        boolean removedWorldGuard = false;
        if (includeWorldGuard && ref.bounds() != null && RegionOps.worldGuardAvailable()) {
            try {
                removedWorldGuard = WorldGuardBridge.remove(ref.level(), ref.id());
            } catch (Throwable failure) {
                realty.logger().log(Level.WARNING, "Deleted region '" + ref.id() + "' from Realty but failed to remove it from WorldGuard", failure);
            }
        }
        Permissions.info(source, "Deleted region '" + ref.id() + "' from Realty"
                + (removedWorldGuard ? " and removed it from WorldGuard." : "."));
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Region members / title transfer / tenant
    // ---------------------------------------------------------------------------------------------

    private boolean canEditMembers(CommandSourceStack source, RegionOps.RegionRef ref) {
        if (Permissions.isAdmin(source)) return true;
        ServerPlayer player = source.getPlayer();
        if (player == null) return false;
        if (ref.bounds() != null && ref.bounds().owners().contains(player.getUUID())) return true;
        RealtyBackend backend = backendOrNull();
        if (backend == null) return false;
        FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
        if (freehold != null && player.getUUID().equals(freehold.titleHolderId())) return true;
        LeaseholdContractEntity lease = backend.getLeaseholdContract(ref.id(), ref.worldId());
        return lease != null && player.getUUID().equals(lease.tenantId());
    }

    private int addMember(CommandContext<CommandSourceStack> ctx, String targetArg, @Nullable String regionArg) {
        return editMember(ctx, targetArg, regionArg, true);
    }

    private int removeMember(CommandContext<CommandSourceStack> ctx, String targetArg, @Nullable String regionArg) {
        return editMember(ctx, targetArg, regionArg, false);
    }

    private int editMember(CommandContext<CommandSourceStack> ctx, String targetArg, @Nullable String regionArg, boolean add) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) return 0;
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, true);
        if (ref == null) return 0;
        if (!canEditMembers(source, ref)) {
            Permissions.error(source, "Only the region owner/tenant or an operator may edit members of '" + ref.id() + "'.");
            return 0;
        }
        if (targetArg.regionMatches(true, 0, "group:", 0, 6)) {
            String group = targetArg.substring(6);
            if (group.isBlank()) {
                Permissions.error(source, "Group name is empty.");
                return 0;
            }
            try {
                boolean changed = add
                        ? WorldGuardBridge.addGroup(ref.level(), ref.id(), group)
                        : WorldGuardBridge.removeGroup(ref.level(), ref.id(), group);
                if (!changed) {
                    Permissions.error(source, "WorldGuard region '" + ref.id() + "' no longer exists.");
                    return 0;
                }
            } catch (Throwable failure) {
                Permissions.error(source, "Could not update WorldGuard members: " + failure.getMessage());
                return 0;
            }
            Permissions.info(source, (add ? "Added group '" : "Removed group '") + group + (add ? "' to '" : "' from '")
                    + ref.id() + "'.");
            return 1;
        }
        UUID targetId;
        try {
            targetId = realty.partyNames().requirePlayer(targetArg);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        try {
            boolean changed = add
                    ? WorldGuardBridge.addMember(ref.level(), ref.id(), targetId)
                    : WorldGuardBridge.removeMember(ref.level(), ref.id(), targetId);
            if (!changed) {
                Permissions.error(source, "WorldGuard region '" + ref.id() + "' no longer exists.");
                return 0;
            }
        } catch (Throwable failure) {
            Permissions.error(source, "Could not update WorldGuard members: " + failure.getMessage());
            return 0;
        }
        String name = realty.partyNames().playerName(targetId);
        Permissions.info(source, (add ? "Added " : "Removed ") + name + (add ? " to '" : " from '") + ref.id() + "'.");
        return 1;
    }

    private int transferTitleHolder(CommandContext<CommandSourceStack> ctx, String playerArg, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) return 0;
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) return 0;
        if (!canEditMembers(source, ref)) {
            Permissions.error(source, "Only the title holder or an operator may transfer '" + ref.id() + "'.");
            return 0;
        }
        UUID newHolder;
        try {
            newHolder = realty.partyNames().requirePlayer(playerArg);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        RealtyBackend.SetTitleHolderResult result = backend.transferTitleHolder(ref.id(), ref.worldId(), newHolder);
        switch (result) {
            case RealtyBackend.SetTitleHolderResult.Success success -> {
                if (ref.bounds() != null) {
                    RegionOps.syncOwner(ref.level(), ref.id(), newHolder);
                    RegionOps.updateChildLandlords(ref.level(), ref.id(), backend, newHolder);
                }
                Permissions.info(source, "Transferred '" + ref.id() + "' from "
                        + (success.previousTitleHolder() == null ? "none" : realty.partyNames().display(success.previousTitleHolder()))
                        + " to " + realty.partyNames().playerName(newHolder) + " and cleared its price.");
            }
            case RealtyBackend.SetTitleHolderResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.SetTitleHolderResult.UpdateFailed ignored ->
                    Permissions.error(source, "The transfer could not be completed; try again.");
            case RealtyBackend.SetTitleHolderResult.NotAuthorized ignored ->
                    Permissions.error(source, "You are not allowed to transfer '" + ref.id() + "'.");
            case RealtyBackend.SetTitleHolderResult.NoChange ignored ->
                    Permissions.error(source, realty.partyNames().playerName(newHolder) + " already holds the title to '" + ref.id() + "'.");
            case RealtyBackend.SetTitleHolderResult.SaleInPayment ignored ->
                    Permissions.error(source, "A buyer is paying for '" + ref.id() + "'; the title cannot change until that sale finishes or falls through.");
        }
        return 1;
    }

    private int setTenant(CommandContext<CommandSourceStack> ctx, String regionArg, String playerArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) return 0;
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) return 0;
        UUID tenantId = null;
        if (!playerArg.equalsIgnoreCase("none") && !playerArg.equalsIgnoreCase("clear")) {
            try {
                tenantId = realty.partyNames().requirePlayer(playerArg);
            } catch (PartyNames.PartyResolutionException failure) {
                Permissions.error(source, failure.getMessage());
                return 0;
            }
        }
        RealtyBackend.SetTenantResult result = backend.setTenant(ref.id(), ref.worldId(), tenantId,
                actor(source, backend, ref), false);
        switch (result) {
            case RealtyBackend.SetTenantResult.Success success -> {
                if (ref.bounds() != null) {
                    RegionOps.syncOwner(ref.level(), ref.id(), tenantId);
                }
                Permissions.info(source, "Tenant of '" + ref.id() + "' changed from "
                        + (success.previousTenant() == null ? "none" : realty.partyNames().playerName(success.previousTenant()))
                        + " to " + (tenantId == null ? "none" : realty.partyNames().playerName(tenantId)) + ".");
            }
            case RealtyBackend.SetTenantResult.NoLeaseholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no leasehold contract.");
            case RealtyBackend.SetTenantResult.UpdateFailed ignored ->
                    Permissions.error(source, "The tenant could not be updated; try again.");
            case RealtyBackend.SetTenantResult.NotAuthorized ignored ->
                    Permissions.error(source, "You are not allowed to change the tenant of '" + ref.id() + "'.");
            case RealtyBackend.SetTenantResult.Occupied ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is occupied; the tenant cannot be changed.");
            case RealtyBackend.SetTenantResult.NoChange ignored ->
                    Permissions.info(source, "The tenant of '" + ref.id() + "' is already unchanged.");
        }
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Set / unset
    // ---------------------------------------------------------------------------------------------

    private int setPrice(CommandContext<CommandSourceStack> ctx, String regionArg, double price) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        if (price <= 0) {
            Permissions.error(source, "Price must be positive.");
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.SetPriceResult result = backend.setPrice(ref.id(), ref.worldId(), price,
                actor(source, backend, ref), false);
        switch (result) {
            case RealtyBackend.SetPriceResult.Success ignored ->
                    Permissions.info(source, "Price of '" + ref.id() + "' set to " + fmt(price) + ".");
            case RealtyBackend.SetPriceResult.NoContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold or leasehold contract.");
            case RealtyBackend.SetPriceResult.AuctionExists ignored ->
                    Permissions.error(source, "Cannot change the price while an auction is running on '" + ref.id() + "'.");
            case RealtyBackend.SetPriceResult.OfferPaymentInProgress ignored ->
                    Permissions.error(source, "Cannot change the price while an accepted offer is being paid for.");
            case RealtyBackend.SetPriceResult.BidPaymentInProgress ignored ->
                    Permissions.error(source, "Cannot change the price while an auction winner is paying.");
            case RealtyBackend.SetPriceResult.NotAuthorized ignored ->
                    Permissions.error(source, "You are not allowed to change the price of '" + ref.id() + "'.");
            case RealtyBackend.SetPriceResult.Occupied ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is occupied; the price cannot be changed.");
            case RealtyBackend.SetPriceResult.UpdateFailed ignored ->
                    Permissions.error(source, "The price could not be updated (the region changed meanwhile); try again.");
        }
        return 1;
    }

    private int unsetPrice(CommandContext<CommandSourceStack> ctx, String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.UnsetPriceResult result = backend.unsetPrice(ref.id(), ref.worldId(), actor(source, backend, ref));
        switch (result) {
            case RealtyBackend.UnsetPriceResult.Success ignored ->
                    Permissions.info(source, "Cleared the asking price of '" + ref.id() + "'.");
            case RealtyBackend.UnsetPriceResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.UnsetPriceResult.OfferPaymentInProgress ignored ->
                    Permissions.error(source, "Cannot clear the price while an accepted offer is being paid for.");
            case RealtyBackend.UnsetPriceResult.BidPaymentInProgress ignored ->
                    Permissions.error(source, "Cannot clear the price while an auction winner is paying.");
            case RealtyBackend.UnsetPriceResult.NotAuthorized ignored ->
                    Permissions.error(source, "You are not allowed to clear the price of '" + ref.id() + "'.");
            case RealtyBackend.UnsetPriceResult.UpdateFailed ignored ->
                    Permissions.error(source, "The price could not be cleared (the region changed meanwhile); try again.");
        }
        return 1;
    }

    private int setDuration(CommandContext<CommandSourceStack> ctx, String regionArg, String durationArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        long seconds;
        try {
            seconds = parseDurationSeconds(durationArg);
        } catch (IllegalArgumentException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.SetDurationResult result = backend.setDuration(ref.id(), ref.worldId(), seconds,
                actor(source, backend, ref), false);
        switch (result) {
            case RealtyBackend.SetDurationResult.Success ignored ->
                    Permissions.info(source, "Lease period of '" + ref.id() + "' set to "
                            + DurationFormatter.format(Duration.ofSeconds(seconds)) + ".");
            case RealtyBackend.SetDurationResult.NoLeaseholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no leasehold contract.");
            case RealtyBackend.SetDurationResult.NotAuthorized ignored ->
                    Permissions.error(source, "You are not allowed to change the lease period of '" + ref.id() + "'.");
            case RealtyBackend.SetDurationResult.Occupied ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is occupied; the lease period cannot be changed.");
            case RealtyBackend.SetDurationResult.UpdateFailed ignored ->
                    Permissions.error(source, "The lease period could not be updated; try again.");
        }
        return 1;
    }

    private int setMaxRenewals(CommandContext<CommandSourceStack> ctx, String regionArg, int maxRenewals) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.SetMaxRenewalsResult result = backend.setMaxRenewals(ref.id(), ref.worldId(), maxRenewals,
                actor(source, backend, ref), false);
        switch (result) {
            case RealtyBackend.SetMaxRenewalsResult.Success ignored ->
                    Permissions.info(source, "Max renewals of '" + ref.id() + "' set to "
                            + (maxRenewals < 0 ? "unlimited." : maxRenewals + "."));
            case RealtyBackend.SetMaxRenewalsResult.NoLeaseholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no leasehold contract.");
            case RealtyBackend.SetMaxRenewalsResult.BelowCurrentExtensions below ->
                    Permissions.error(source, "That is below the " + below.currentExtensions() + " renewals already used.");
            case RealtyBackend.SetMaxRenewalsResult.NotAuthorized ignored ->
                    Permissions.error(source, "You are not allowed to change the renewal limit of '" + ref.id() + "'.");
            case RealtyBackend.SetMaxRenewalsResult.Occupied ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is occupied; the renewal limit cannot be changed.");
            case RealtyBackend.SetMaxRenewalsResult.UpdateFailed ignored ->
                    Permissions.error(source, "The renewal limit could not be updated; try again.");
        }
        return 1;
    }

    private int setAuthority(CommandContext<CommandSourceStack> ctx, String regionArg, String partyArg) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.requireAdmin(source, "change a region's authority")) {
            return 0;
        }
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        Party authority;
        try {
            authority = realty.partyNames().resolveParty(partyArg, backend);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        RealtyBackend.SetAuthorityResult result = backend.setAuthority(ref.id(), ref.worldId(), authority);
        switch (result) {
            case RealtyBackend.SetAuthorityResult.Success success ->
                    Permissions.info(source, "Authority of '" + ref.id() + "' changed from "
                            + realty.partyNames().display(success.previousAuthority()) + " to "
                            + realty.partyNames().display(authority) + ".");
            case RealtyBackend.SetAuthorityResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.SetAuthorityResult.UpdateFailed ignored ->
                    Permissions.error(source, "The authority could not be updated; try again.");
        }
        return 1;
    }

    private int setTitleHolder(CommandContext<CommandSourceStack> ctx, String regionArg, String playerArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID newHolder = null;
        if (!playerArg.equalsIgnoreCase("none") && !playerArg.equalsIgnoreCase("clear")) {
            try {
                Party party = realty.partyNames().resolveParty(playerArg, backend);
                if (!(party instanceof Party.Personal personal)) {
                    Permissions.error(source, "A title holder must be a player, not " + playerArg + ".");
                    return 0;
                }
                newHolder = personal.playerUuid();
            } catch (PartyNames.PartyResolutionException failure) {
                Permissions.error(source, failure.getMessage());
                return 0;
            }
        }
        RealtyBackend.SetTitleHolderResult result = backend.setTitleHolder(ref.id(), ref.worldId(), newHolder,
                actor(source, backend, ref));
        switch (result) {
            case RealtyBackend.SetTitleHolderResult.Success success -> {
                if (ref.bounds() != null) {
                    RegionOps.syncOwner(ref.level(), ref.id(), newHolder);
                }
                Permissions.info(source, "Title holder of '" + ref.id() + "' changed from "
                        + (success.previousTitleHolder() == null ? "none" : realty.partyNames().display(success.previousTitleHolder()))
                        + " to " + (newHolder == null ? "none" : realty.partyNames().playerName(newHolder)) + ".");
            }
            case RealtyBackend.SetTitleHolderResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.SetTitleHolderResult.UpdateFailed ignored ->
                    Permissions.error(source, "The title holder could not be updated; try again.");
            case RealtyBackend.SetTitleHolderResult.NotAuthorized ignored ->
                    Permissions.error(source, "You are not allowed to change the title holder of '" + ref.id() + "'.");
            case RealtyBackend.SetTitleHolderResult.NoChange ignored ->
                    Permissions.info(source, "The title holder of '" + ref.id() + "' is already unchanged.");
            case RealtyBackend.SetTitleHolderResult.SaleInPayment ignored ->
                    Permissions.error(source, "A buyer is paying for '" + ref.id() + "'; the title cannot change until that sale finishes or falls through.");
        }
        return 1;
    }

    private int setLandlord(CommandContext<CommandSourceStack> ctx, String regionArg, String partyArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        Party landlord;
        try {
            landlord = realty.partyNames().resolveParty(partyArg, backend);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        RealtyBackend.SetLandlordResult result = backend.setLandlord(ref.id(), ref.worldId(), landlord,
                actor(source, backend, ref), false);
        switch (result) {
            case RealtyBackend.SetLandlordResult.Success success ->
                    Permissions.info(source, "Landlord of '" + ref.id() + "' changed from "
                            + realty.partyNames().display(success.previousLandlord()) + " to "
                            + realty.partyNames().display(landlord) + ".");
            case RealtyBackend.SetLandlordResult.NoLeaseholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no leasehold contract.");
            case RealtyBackend.SetLandlordResult.UpdateFailed ignored ->
                    Permissions.error(source, "The landlord could not be updated; try again.");
            case RealtyBackend.SetLandlordResult.Occupied ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is occupied; the landlord cannot be changed.");
            case RealtyBackend.SetLandlordResult.NotAllowedToReassign current ->
                    Permissions.error(source, "You may not reassign the landlord role from "
                            + realty.partyNames().display(current.current()) + ".");
            case RealtyBackend.SetLandlordResult.NotAllowedToAssign requested ->
                    Permissions.error(source, "You do not manage " + realty.partyNames().display(requested.requested())
                            + ", so you cannot make it the landlord.");
            case RealtyBackend.SetLandlordResult.NoChange ignored ->
                    Permissions.info(source, "That party is already the landlord of '" + ref.id() + "'.");
        }
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Buy / rent / unrent / extend
    // ---------------------------------------------------------------------------------------------

    private int buy(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = economy(source);
        if (economy == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        boolean bypass = Permissions.isAdmin(source);
        ActorContext buyerCtx = ActorContextFactory.forRegion(player, bypass, backend, ref.id(), ref.worldId());
        RealtyBackend.BuyResult result;
        try {
            result = backend.executeBuy(ref.id(), ref.worldId(), buyerCtx, bypass);
        } catch (RuntimeException failure) {
            Permissions.error(source, "Purchase failed: " + failure.getMessage());
            return 0;
        }
        switch (result) {
            case RealtyBackend.BuyResult.NotAuthorizedToSpend ignored ->
                    Permissions.error(source, "You are not allowed to spend that account's money.");
            case RealtyBackend.BuyResult.Success success -> {
                return completeBuy(source, player, backend, economy, ref, success);
            }
            case RealtyBackend.BuyResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.BuyResult.NotForFreehold ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is not for sale (no asking price is set).");
            case RealtyBackend.BuyResult.IsAuthority ignored ->
                    Permissions.error(source, "You act for the authority that owns '" + ref.id() + "', so you cannot buy it.");
            case RealtyBackend.BuyResult.IsTitleHolder ignored ->
                    Permissions.error(source, "You already hold the title to '" + ref.id() + "'.");
            case RealtyBackend.BuyResult.UpdateFailed ignored ->
                    Permissions.error(source, "The purchase could not be completed (the region changed meanwhile); try again.");
        }
        return 0;
    }

    private int completeBuy(CommandSourceStack source, ServerPlayer player, RealtyBackend backend,
                            EconomyService economy, RegionOps.RegionRef ref, RealtyBackend.BuyResult.Success success) {
        UUID buyerId = player.getUUID();
        Party buyer = Party.personal(buyerId);
        Party seller = sellerOf(success.titleHolder(), success.authority());
        FeeQuote fees = success.fees();
        double owed = fees.buyerTotal();
        if (owed > 0) {
            double balance = economy.balance(buyer);
            if (balance + 0.0001 < owed) {
                backend.rollbackBuy(ref.id(), ref.worldId(), buyer, success);
                Permissions.error(source, "Insufficient funds: you need " + fmt(owed) + " but have " + fmt(balance)
                        + ". The purchase was rolled back.");
                return 0;
            }
            List<Payment> payments = new ArrayList<>();
            payments.add(new Payment(seller, fees.sellerReceives(), "Plot Purchase: " + ref.id()));
            for (FeeLine line : fees.lines()) {
                payments.add(new Payment(line.recipient(), line.amount(),
                        "Plot Purchase fee (" + line.source() + "): " + ref.id()));
            }
            List<Payment> made = new ArrayList<>();
            for (Payment payment : payments) {
                if (payment.amount() <= 0) {
                    continue;
                }
                PaymentResult outcome = economy.transfer(buyer, payment.to(), payment.amount(), payment.memo(), buyerId);
                if (outcome instanceof PaymentResult.Failure failure) {
                    reversePayments(economy, buyer, buyerId, ref.id(), made);
                    backend.rollbackBuy(ref.id(), ref.worldId(), buyer, success);
                    Permissions.error(source, "Payment failed (" + failure.errorMessage()
                            + "); the purchase was rolled back.");
                    return 0;
                }
                made.add(payment);
            }
        }
        try {
            backend.recordBuyFees(ref.id(), ref.worldId(), buyer, buyerId, seller, fees);
        } catch (RuntimeException failure) {
            realty.logger().log(Level.SEVERE, "The buy of " + ref.id() + " by " + buyerId
                    + " was paid, but its fees could not be recorded", failure);
        }
        if (ref.bounds() != null) {
            RegionOps.syncOwner(ref.level(), ref.id(), buyerId);
            RegionOps.updateChildLandlords(ref.level(), ref.id(), backend, buyerId);
        }
        Permissions.info(source, "Purchased '" + ref.id() + "' for " + fmt(success.price())
                + (owed > success.price() ? " (total paid " + fmt(owed) + " incl. fees)" : "")
                + ". You are now the title holder.");
        return 1;
    }

    private void reversePayments(EconomyService economy, Party buyer, UUID buyerId, String regionId, List<Payment> made) {
        for (int index = made.size() - 1; index >= 0; index--) {
            Payment payment = made.get(index);
            PaymentResult reversal = economy.transfer(payment.to(), buyer, payment.amount(),
                    "Plot Purchase reversal: " + regionId, buyerId);
            if (reversal instanceof PaymentResult.Failure failure) {
                realty.logger().severe("A failed buy of " + regionId + " could not be reversed (" + failure.errorMessage()
                        + "): " + realty.partyNames().display(payment.to()) + " still holds "
                        + fmt(payment.amount()) + " paid by " + buyerId + ". Return it by hand.");
            }
        }
    }

    private int rent(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = economy(source);
        if (economy == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID tenantId = player.getUUID();
        RealtyBackend.RentResult result = backend.rentRegion(ref.id(), ref.worldId(), tenantId);
        switch (result) {
            case RealtyBackend.RentResult.Success success -> {
                double price = success.price();
                if (price > 0) {
                    double balance = economy.balance(Party.personal(tenantId));
                    if (balance + 0.0001 < price) {
                        backend.rollbackRent(ref.id(), ref.worldId(), tenantId, success);
                        Permissions.error(source, "Insufficient funds: you need " + fmt(price) + " but have "
                                + fmt(balance) + ". The rental was rolled back.");
                        return 0;
                    }
                    PaymentResult payment = economy.transfer(Party.personal(tenantId), success.landlord(), price,
                            "Rental Payment: " + ref.id(), tenantId);
                    if (payment instanceof PaymentResult.Failure failure) {
                        backend.rollbackRent(ref.id(), ref.worldId(), tenantId, success);
                        Permissions.error(source, "Payment failed (" + failure.errorMessage()
                                + "); the rental was rolled back.");
                        return 0;
                    }
                }
                if (ref.bounds() != null) {
                    RegionOps.syncOwner(ref.level(), ref.id(), tenantId);
                }
                Permissions.info(source, "Rented '" + ref.id() + "' for " + fmt(price) + " per "
                        + DurationFormatter.format(Duration.ofSeconds(success.durationSeconds())) + ".");
                return 1;
            }
            case RealtyBackend.RentResult.NoLeaseholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no leasehold contract.");
            case RealtyBackend.RentResult.AlreadyOccupied ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is already rented.");
            case RealtyBackend.RentResult.NotAcceptingTenants ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is not accepting tenants.");
            case RealtyBackend.RentResult.UpdateFailed ignored ->
                    Permissions.error(source, "The rental could not be completed (the region changed meanwhile); try again.");
        }
        return 0;
    }

    private int unrent(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = economy(source);
        if (economy == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID tenantId = player.getUUID();
        RealtyBackend.UnrentResult result = backend.unrentRegion(ref.id(), ref.worldId(), tenantId);
        switch (result) {
            case RealtyBackend.UnrentResult.Success success -> {
                double refund = success.refund();
                if (refund > 0) {
                    PaymentResult payment = economy.transfer(success.landlord(), Party.personal(success.tenantId()),
                            refund, "Early Lease Termination Refund: " + ref.id(), tenantId);
                    if (payment instanceof PaymentResult.Failure failure) {
                        backend.rollbackUnrent(ref.id(), ref.worldId(), tenantId, success);
                        Permissions.error(source, "Your refund could not be paid (" + failure.errorMessage()
                                + "); the unrent was rolled back.");
                        return 0;
                    }
                }
                if (ref.bounds() != null) {
                    RegionOps.syncOwner(ref.level(), ref.id(), null);
                }
                Permissions.info(source, "You have unrented '" + ref.id() + "'."
                        + (refund > 0 ? " Refund: " + fmt(refund) + "." : ""));
                return 1;
            }
            case RealtyBackend.UnrentResult.NoLeaseholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no leasehold contract.");
            case RealtyBackend.UnrentResult.Terminating ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is already scheduled for termination and can only end on its effective date.");
            case RealtyBackend.UnrentResult.UpdateFailed ignored ->
                    Permissions.error(source, "You are not the current tenant of '" + ref.id() + "', or the region changed meanwhile.");
        }
        return 0;
    }

    private int extend(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = economy(source);
        if (economy == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID tenantId = player.getUUID();
        RealtyBackend.RenewLeaseholdResult result = backend.renewLeasehold(ref.id(), ref.worldId(), tenantId);
        switch (result) {
            case RealtyBackend.RenewLeaseholdResult.Success success -> {
                double price = success.price();
                if (price > 0) {
                    double balance = economy.balance(Party.personal(tenantId));
                    if (balance + 0.0001 < price) {
                        backend.rollbackRenewLeasehold(ref.id(), ref.worldId(), tenantId, success);
                        Permissions.error(source, "Insufficient funds: you need " + fmt(price) + " but have "
                                + fmt(balance) + ". The extension was rolled back.");
                        return 0;
                    }
                    PaymentResult payment = economy.transfer(Party.personal(tenantId), success.landlord(), price,
                            "Lease Extension Payment: " + ref.id(), tenantId);
                    if (payment instanceof PaymentResult.Failure failure) {
                        backend.rollbackRenewLeasehold(ref.id(), ref.worldId(), tenantId, success);
                        Permissions.error(source, "Payment failed (" + failure.errorMessage()
                                + "); the extension was rolled back.");
                        return 0;
                    }
                }
                Permissions.info(source, "Extended your lease of '" + ref.id() + "' by one period for " + fmt(price) + ".");
                return 1;
            }
            case RealtyBackend.RenewLeaseholdResult.NoLeaseholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no leasehold contract.");
            case RealtyBackend.RenewLeaseholdResult.NoExtensionsRemaining ignored ->
                    Permissions.error(source, "No extensions remain on your lease of '" + ref.id() + "'.");
            case RealtyBackend.RenewLeaseholdResult.Terminating ignored ->
                    Permissions.error(source, "Your lease of '" + ref.id() + "' is scheduled for termination and cannot be extended.");
            case RealtyBackend.RenewLeaseholdResult.UpdateFailed ignored ->
                    Permissions.error(source, "You are not the current tenant of '" + ref.id() + "', or the region changed meanwhile.");
        }
        return 0;
    }

    // ---------------------------------------------------------------------------------------------
    // Offers
    // ---------------------------------------------------------------------------------------------

    private int offerSend(CommandContext<CommandSourceStack> ctx, double price, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        boolean bypass = Permissions.isAdmin(source);
        ActorContext offerer = ActorContextFactory.forRegion(player, bypass, backend, ref.id(), ref.worldId());
        RealtyBackend.OfferResult result = backend.placeOffer(ref.id(), ref.worldId(), offerer, price, bypass);
        switch (result) {
            case RealtyBackend.OfferResult.NotAuthorizedToSpend ignored ->
                    Permissions.error(source, "You are not allowed to spend that account's money.");
            case RealtyBackend.OfferResult.Success ignored ->
                    Permissions.info(source, "Offer of " + fmt(price) + " placed on '" + ref.id() + "'.");
            case RealtyBackend.OfferResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.OfferResult.NotAcceptingOffers ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' is not accepting offers (the title holder can enable them with /realty offer toggle true " + ref.id() + ").");
            case RealtyBackend.OfferResult.IsOwner ignored ->
                    Permissions.error(source, "You own or act for '" + ref.id() + "', so you cannot make an offer on it.");
            case RealtyBackend.OfferResult.AlreadyHasOffer ignored ->
                    Permissions.error(source, "You already have an open offer on '" + ref.id() + "'.");
            case RealtyBackend.OfferResult.AuctionExists ignored ->
                    Permissions.error(source, "An auction is running on '" + ref.id() + "'; offers are not accepted.");
            case RealtyBackend.OfferResult.InsertFailed ignored ->
                    Permissions.error(source, "Your offer could not be recorded; try again.");
            case RealtyBackend.OfferResult.Cancelled ignored ->
                    Permissions.error(source, "The offer was cancelled.");
        }
        return 1;
    }

    private int offerAccept(CommandContext<CommandSourceStack> ctx, String playerArg, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID offererId;
        try {
            offererId = realty.partyNames().requirePlayer(playerArg);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        ActorContext ctxActor = ActorContextFactory.forRegion(player, Permissions.isAdmin(source), backend, ref.id(), ref.worldId());
        RealtyBackend.AcceptOfferResult result = backend.acceptOffer(ref.id(), ref.worldId(), ctxActor, offererId);
        switch (result) {
            case RealtyBackend.AcceptOfferResult.Success success ->
                    Permissions.info(source, "Accepted " + realty.partyNames().playerName(offererId) + "'s offer of "
                            + fmt(success.price()) + " on '" + ref.id() + "'. They owe " + fmt(success.totalDue())
                            + " by " + fmtTime(success.paymentDeadline()) + " (pay with /realty offer pay <amount> " + ref.id() + ").");
            case RealtyBackend.AcceptOfferResult.NotSanctioned ignored ->
                    Permissions.error(source, "Only the authority manager, title holder or a sanctioned auctioneer may accept offers on '" + ref.id() + "'.");
            case RealtyBackend.AcceptOfferResult.NoOffer ignored ->
                    Permissions.error(source, "No open offer from " + realty.partyNames().playerName(offererId) + " on '" + ref.id() + "'.");
            case RealtyBackend.AcceptOfferResult.AuctionExists ignored ->
                    Permissions.error(source, "An auction is running on '" + ref.id() + "'.");
            case RealtyBackend.AcceptOfferResult.AlreadyAccepted ignored ->
                    Permissions.error(source, "That offer has already been accepted.");
            case RealtyBackend.AcceptOfferResult.InsertFailed ignored ->
                    Permissions.error(source, "The offer could not be accepted; try again.");
            case RealtyBackend.AcceptOfferResult.NoHoldingAccount ignored ->
                    Permissions.error(source, "No usable holding account is configured, so offers cannot be accepted right now.");
            case RealtyBackend.AcceptOfferResult.Cancelled ignored ->
                    Permissions.error(source, "The offer acceptance was cancelled.");
        }
        return 1;
    }

    private int offerReject(CommandContext<CommandSourceStack> ctx, String playerArg, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID offererId;
        try {
            offererId = realty.partyNames().requirePlayer(playerArg);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        ActorContext ctxActor = ActorContextFactory.forRegion(player, Permissions.isAdmin(source), backend, ref.id(), ref.worldId());
        RealtyBackend.RejectOfferResult result = backend.rejectOffer(ref.id(), ref.worldId(), ctxActor, offererId);
        switch (result) {
            case RealtyBackend.RejectOfferResult.Success success ->
                    Permissions.info(source, "Rejected " + realty.partyNames().display(success.offerer().party())
                            + "'s offer on '" + ref.id() + "'.");
            case RealtyBackend.RejectOfferResult.NotSanctioned ignored ->
                    Permissions.error(source, "Only the authority manager, title holder or a sanctioned auctioneer may reject offers on '" + ref.id() + "'.");
            case RealtyBackend.RejectOfferResult.NoOffer ignored ->
                    Permissions.error(source, "No open offer from " + realty.partyNames().playerName(offererId) + " on '" + ref.id() + "'.");
            case RealtyBackend.RejectOfferResult.OfferAccepted ignored ->
                    Permissions.error(source, "That offer has already been accepted and can no longer be rejected.");
        }
        return 1;
    }

    private int offerWithdraw(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.WithdrawOfferResult result = backend.withdrawOffer(ref.id(), ref.worldId(), player.getUUID());
        switch (result) {
            case RealtyBackend.WithdrawOfferResult.NotAuthorizedToSpend ignored ->
                    Permissions.error(source, "You are not allowed to spend that account's money.");
            case RealtyBackend.WithdrawOfferResult.Success ignored ->
                    Permissions.info(source, "Withdrew your offer on '" + ref.id() + "'.");
            case RealtyBackend.WithdrawOfferResult.NoOffer ignored ->
                    Permissions.error(source, "You have no open offer on '" + ref.id() + "'.");
            case RealtyBackend.WithdrawOfferResult.OfferAccepted ignored ->
                    Permissions.error(source, "Your offer on '" + ref.id() + "' has already been accepted and cannot be withdrawn.");
        }
        return 1;
    }

    private int offerToggle(CommandContext<CommandSourceStack> ctx, boolean enabled, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.ToggleOffersResult result = backend.toggleOffers(ref.id(), ref.worldId(),
                actor(source, backend, ref), enabled);
        switch (result) {
            case RealtyBackend.ToggleOffersResult.Success success ->
                    Permissions.info(source, "Offers on '" + ref.id() + "' are now "
                            + (success.acceptingOffers() ? "enabled." : "disabled."));
            case RealtyBackend.ToggleOffersResult.NotSanctioned ignored ->
                    Permissions.error(source, "Only the authority manager, title holder or a sanctioned auctioneer may change offers on '" + ref.id() + "'.");
            case RealtyBackend.ToggleOffersResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.ToggleOffersResult.UpdateFailed ignored ->
                    Permissions.error(source, "The offer setting could not be updated; try again.");
            case RealtyBackend.ToggleOffersResult.NoChange ignored ->
                    Permissions.info(source, "Offers on '" + ref.id() + "' are already " + (enabled ? "enabled." : "disabled."));
        }
        return 1;
    }

    private int offerList(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        if (regionArg != null) {
            RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
            if (ref == null) {
                return 0;
            }
            RealtyBackend.OfferListing listing = null;
            for (RealtyBackend.OfferListing candidate : backend.listOfferListings()) {
                if (candidate.regionId().equals(ref.id()) && candidate.worldId().equals(ref.worldId())) {
                    listing = candidate;
                    break;
                }
            }
            if (listing == null) {
                Permissions.info(source, "Region '" + ref.id() + "' is not accepting offers and has no offers in payment.");
                return 1;
            }
            Permissions.info(source, "Offers on '" + ref.id() + "' (authority " + realty.partyNames().display(listing.authority())
                    + ", title holder " + (listing.titleHolder() == null ? "none" : realty.partyNames().display(listing.titleHolder()))
                    + ", price " + (listing.price() == null ? "not for sale" : fmt(listing.price())) + "):");
            for (InboundOfferView offer : listing.offers()) {
                Permissions.info(source, "- " + realty.partyNames().display(offer.offerer()) + ": " + fmt(offer.offerPrice())
                        + " placed " + fmtTime(offer.offerTime()) + (offer.accepted()
                        ? " [ACCEPTED; paid " + fmt(offer.currentPayment() == null ? 0 : offer.currentPayment())
                        + " by " + fmtTime(offer.paymentDeadline()) + "]" : " [open]"));
            }
            return 1;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        List<OutboundOfferView> outbound = backend.listOutboundOffers(playerId);
        List<InboundOfferView> inbound = backend.listInboundOffers(playerId);
        Permissions.info(source, "Your offers (outbox): " + (outbound.isEmpty() ? "none" : outbound.size()));
        for (OutboundOfferView offer : outbound) {
            Permissions.info(source, "- " + offer.worldGuardRegionId() + ": " + fmt(offer.offerPrice())
                    + " placed " + fmtTime(offer.offerTime()) + (offer.accepted()
                    ? " [ACCEPTED; paid " + fmt(offer.currentPayment() == null ? 0 : offer.currentPayment())
                    + " by " + fmtTime(offer.paymentDeadline()) + "]" : " [open]"));
        }
        Permissions.info(source, "Offers on your regions (inbox): " + (inbound.isEmpty() ? "none" : inbound.size()));
        for (InboundOfferView offer : inbound) {
            Permissions.info(source, "- " + realty.partyNames().display(offer.offerer()) + " on " + offer.worldGuardRegionId()
                    + ": " + fmt(offer.offerPrice()) + " placed " + fmtTime(offer.offerTime()) + (offer.accepted()
                    ? " [ACCEPTED; paid " + fmt(offer.currentPayment() == null ? 0 : offer.currentPayment())
                    + " by " + fmtTime(offer.paymentDeadline()) + "]" : " [open]"));
        }
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Instalment payments (offer pay / auction paybid)
    // ---------------------------------------------------------------------------------------------

    private int payInstalment(CommandContext<CommandSourceStack> ctx, boolean auction, double amount,
                              @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = economy(source);
        if (economy == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        // Money moves in whole cents: the backend rounds to cents too, so pass the same figure on.
        amount = Money.cents(amount);
        if (amount <= 0) {
            Permissions.error(source, "Payment amount must be positive.");
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        if (auction) {
            RealtyBackend.PayBidResult result = backend.payBid(ref.id(), ref.worldId(), player.getUUID(), amount);
            switch (result) {
                case RealtyBackend.PayBidResult.NotAuthorizedToSpend ignored ->
                        Permissions.error(source, "You are not allowed to spend that account's money.");
                case RealtyBackend.PayBidResult.Success success -> {
                    return settleInstalment(source, player, backend, economy, ref, true, amount, success.oldRules(),
                            success.authority(), success.titleHolder(), false, success.remaining());
                }
                case RealtyBackend.PayBidResult.FullyPaid paid -> {
                    return settleInstalment(source, player, backend, economy, ref, true, amount, paid.oldRules(),
                            paid.authority(), paid.titleHolder(), true, 0);
                }
                case RealtyBackend.PayBidResult.NoPaymentRecord ignored ->
                        Permissions.error(source, "You have no winning bid payment due on '" + ref.id() + "'.");
                case RealtyBackend.PayBidResult.PaymentExpired ignored ->
                        Permissions.error(source, "Your payment window for '" + ref.id() + "' has expired.");
                case RealtyBackend.PayBidResult.ExceedsAmountOwed owed ->
                        Permissions.error(source, "That exceeds what you owe (" + fmt(owed.amountOwed()) + ").");
                case RealtyBackend.PayBidResult.PaymentInProgress ignored ->
                        Permissions.error(source, "An earlier instalment is still pending; try again shortly.");
                case RealtyBackend.PayBidResult.InvalidAmount ignored ->
                        Permissions.error(source, "Invalid payment amount.");
            }
        } else {
            RealtyBackend.PayOfferResult result = backend.payOffer(ref.id(), ref.worldId(), player.getUUID(), amount);
            switch (result) {
                case RealtyBackend.PayOfferResult.NotAuthorizedToSpend ignored ->
                        Permissions.error(source, "You are not allowed to spend that account's money.");
                case RealtyBackend.PayOfferResult.Success success -> {
                    return settleInstalment(source, player, backend, economy, ref, false, amount, success.oldRules(),
                            success.authority(), success.titleHolder(), false, success.remaining());
                }
                case RealtyBackend.PayOfferResult.FullyPaid paid -> {
                    return settleInstalment(source, player, backend, economy, ref, false, amount, paid.oldRules(),
                            paid.authority(), paid.titleHolder(), true, 0);
                }
                case RealtyBackend.PayOfferResult.NoPaymentRecord ignored ->
                        Permissions.error(source, "You have no accepted offer payment due on '" + ref.id() + "'.");
                case RealtyBackend.PayOfferResult.PaymentExpired ignored ->
                        Permissions.error(source, "Your payment window for '" + ref.id() + "' has expired.");
                case RealtyBackend.PayOfferResult.ExceedsAmountOwed owed ->
                        Permissions.error(source, "That exceeds what you owe (" + fmt(owed.amountOwed()) + ").");
                case RealtyBackend.PayOfferResult.PaymentInProgress ignored ->
                        Permissions.error(source, "An earlier instalment is still pending; try again shortly.");
                case RealtyBackend.PayOfferResult.InvalidAmount ignored ->
                        Permissions.error(source, "Invalid payment amount.");
            }
        }
        return 0;
    }

    private int settleInstalment(CommandSourceStack source, ServerPlayer player, RealtyBackend backend,
                                 EconomyService economy, RegionOps.RegionRef ref, boolean auction, double amount,
                                 boolean oldRules, Party authority, @Nullable Party titleHolder, boolean fullyPaid,
                                 double remaining) {
        UUID payerId = player.getUUID();
        Party payer = Party.personal(payerId);
        Party recipient;
        if (oldRules) {
            recipient = sellerOf(titleHolder, authority);
        } else {
            if (!economy.holdingUsable()) {
                rollbackInstalment(backend, ref, auction, payerId, amount);
                Permissions.error(source, "The holding account is unavailable (" + economy.holdingProblem()
                        + "); your payment was cancelled.");
                return 0;
            }
            Party holdingParty = economy.holding().party().orElse(null);
            if (holdingParty == null) {
                rollbackInstalment(backend, ref, auction, payerId, amount);
                Permissions.error(source, "The holding account is unavailable; your payment was cancelled.");
                return 0;
            }
            recipient = holdingParty;
        }
        double balance = economy.balance(payer);
        if (balance + 0.0001 < amount) {
            rollbackInstalment(backend, ref, auction, payerId, amount);
            Permissions.error(source, "Insufficient funds: you need " + fmt(amount) + " but have " + fmt(balance)
                    + ". Nothing was paid.");
            return 0;
        }
        String memo = (auction ? "Auction Bid Payment: " : "Offer Payment: ") + ref.id();
        PaymentResult payment = economy.transfer(payer, recipient, amount, memo, payerId);
        if (payment instanceof PaymentResult.Failure failure) {
            rollbackInstalment(backend, ref, auction, payerId, amount);
            Permissions.error(source, "Payment failed (" + failure.errorMessage() + "); nothing was recorded.");
            return 0;
        }
        boolean confirmed = auction
                ? backend.confirmPayBid(ref.id(), ref.worldId(), payer, payerId, amount, oldRules)
                : backend.confirmPayOffer(ref.id(), ref.worldId(), payer, payerId, amount, oldRules);
        if (!confirmed) {
            Permissions.error(source, "Your payment of " + fmt(amount) + " was taken, but the sale ended before it could "
                    + "be recorded. " + (oldRules ? "The money went to the seller; an admin will settle it with you."
                    : "A refund has been recorded and will be paid from the holding account."));
            return 0;
        }
        if (!fullyPaid) {
            Permissions.info(source, "Paid " + fmt(amount) + " towards your purchase of '" + ref.id()
                    + "'. Remaining balance: " + fmt(remaining) + ".");
            return 1;
        }
        boolean finalized = auction
                ? backend.finalizeBidPurchase(ref.id(), ref.worldId(), payer)
                : backend.finalizeOfferPurchase(ref.id(), ref.worldId(), payer);
        if (!finalized) {
            Permissions.info(source, "Paid " + fmt(amount) + " in full for '" + ref.id()
                    + "'. The ownership transfer is pending and will be completed automatically; check /realty info "
                    + ref.id() + ".");
            return 1;
        }
        if (ref.bounds() != null) {
            RegionOps.syncOwner(ref.level(), ref.id(), payerId);
            RegionOps.updateChildLandlords(ref.level(), ref.id(), backend, payerId);
        }
        if (!oldRules) {
            economy.payDuePayouts();
            economy.payDueRefunds();
        }
        Permissions.info(source, "Paid " + fmt(amount) + " in full. You are now the title holder of '" + ref.id() + "'.");
        return 1;
    }

    private static void rollbackInstalment(RealtyBackend backend, RegionOps.RegionRef ref, boolean auction,
                                           UUID payerId, double amount) {
        try {
            if (auction) {
                backend.rollbackPayBid(ref.id(), ref.worldId(), Party.personal(payerId), amount);
            } else {
                backend.rollbackPayOffer(ref.id(), ref.worldId(), Party.personal(payerId), amount);
            }
        } catch (RuntimeException ignored) {
            // The pending instalment is reported as stuck by the backend; nothing more to do here.
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Auctions
    // ---------------------------------------------------------------------------------------------

    private int auctionCreate(CommandContext<CommandSourceStack> ctx, String regionArg, @Nullable String bidDurationArg,
                              @Nullable String paymentDurationArg, @Nullable Double minBidArg,
                              @Nullable Double minStepArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyConfig.Auction defaults = realty.config().auction();
        long bidDuration;
        long paymentDuration;
        try {
            bidDuration = bidDurationArg != null ? parseDurationSeconds(bidDurationArg) : defaults.bidDurationSeconds();
            paymentDuration = paymentDurationArg != null ? parseDurationSeconds(paymentDurationArg) : defaults.paymentDurationSeconds();
        } catch (IllegalArgumentException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        double minBid;
        if (minBidArg != null) {
            minBid = minBidArg;
        } else {
            FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
            minBid = freehold != null && freehold.price() != null && freehold.price() > 0
                    ? freehold.price() : defaults.defaultMinBid();
        }
        double minStep = minStepArg != null ? minStepArg : defaults.defaultMinStep();
        if (minBid <= 0 || minStep <= 0) {
            Permissions.error(source, "Minimum bid and minimum step must be positive.");
            return 0;
        }
        RealtyBackend.CreateAuctionResult result = backend.createAuction(ref.id(), ref.worldId(),
                actor(source, backend, ref), bidDuration, paymentDuration, minBid, minStep);
        switch (result) {
            case RealtyBackend.CreateAuctionResult.Success ignored ->
                    Permissions.info(source, "Auction started on '" + ref.id() + "': min bid " + fmt(minBid)
                            + ", min step " + fmt(minStep) + ", bidding window "
                            + DurationFormatter.format(Duration.ofSeconds(bidDuration)) + ", payment window "
                            + DurationFormatter.format(Duration.ofSeconds(paymentDuration)) + ".");
            case RealtyBackend.CreateAuctionResult.NotSanctioned ignored ->
                    Permissions.error(source, "Only the authority manager, title holder or a sanctioned auctioneer may start an auction on '" + ref.id() + "'.");
            case RealtyBackend.CreateAuctionResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.CreateAuctionResult.OffersExist ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' already has offers; offers and auctions are mutually exclusive.");
            case RealtyBackend.CreateAuctionResult.Cancelled ignored ->
                    Permissions.error(source, "The auction was cancelled.");
        }
        return 1;
    }

    private int auctionBid(CommandContext<CommandSourceStack> ctx, double amount, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        boolean bypass = Permissions.isAdmin(source);
        ActorContext bidder = ActorContextFactory.forRegion(player, bypass, backend, ref.id(), ref.worldId());
        RealtyBackend.BidResult result = backend.performBid(ref.id(), ref.worldId(), bidder, amount, bypass);
        switch (result) {
            case RealtyBackend.BidResult.NotAuthorizedToSpend ignored ->
                    Permissions.error(source, "You are not allowed to spend that account's money.");
            case RealtyBackend.BidResult.Success success ->
                    Permissions.info(source, "Bid of " + fmt(amount) + " placed on '" + ref.id() + "'."
                            + (success.previousBidder() != null
                            ? " You outbid " + realty.partyNames().display(success.previousBidder().party()) + "." : ""));
            case RealtyBackend.BidResult.NoAuction ignored ->
                    Permissions.error(source, "No active auction on '" + ref.id() + "'.");
            case RealtyBackend.BidResult.IsOwner ignored ->
                    Permissions.error(source, "You own or act for '" + ref.id() + "', so you cannot bid on it.");
            case RealtyBackend.BidResult.BidTooLowMinimum low ->
                    Permissions.error(source, "Your bid is too low: the minimum bid is " + fmt(low.minBid()) + ".");
            case RealtyBackend.BidResult.BidTooLowCurrent low ->
                    Permissions.error(source, "Your bid is too low: the current highest bid is " + fmt(low.currentHighest()) + ".");
            case RealtyBackend.BidResult.AlreadyHighestBidder ignored ->
                    Permissions.error(source, "You are already the highest bidder.");
            case RealtyBackend.BidResult.BiddingClosed ignored ->
                    Permissions.error(source, "Bidding on '" + ref.id() + "' has closed; the auction awaits payment.");
            case RealtyBackend.BidResult.Cancelled ignored ->
                    Permissions.error(source, "The bid was cancelled.");
        }
        return 1;
    }

    private int auctionCancel(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.CancelAuctionResult result = backend.cancelAuction(ref.id(), ref.worldId());
        if (result.deleted() <= 0) {
            Permissions.info(source, "No active auction on '" + ref.id() + "'.");
            return 1;
        }
        StringBuilder message = new StringBuilder("Cancelled the auction on '").append(ref.id()).append("'.");
        if (!result.bidders().isEmpty()) {
            message.append(" Bidders: ");
            for (int index = 0; index < result.bidders().size(); index++) {
                if (index > 0) {
                    message.append(", ");
                }
                message.append(realty.partyNames().display(result.bidders().get(index).party()));
            }
            message.append('.');
        }
        Permissions.info(source, message.toString());
        return 1;
    }

    private int auctionList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        List<RealtyBackend.ActiveAuction> auctions = backend.listActiveAuctions();
        if (auctions.isEmpty()) {
            Permissions.info(source, "No active auctions.");
            return 1;
        }
        Permissions.info(source, "Active auctions (" + auctions.size() + "):");
        for (RealtyBackend.ActiveAuction active : auctions) {
            String highest = active.highestBid() == null ? "none"
                    : fmt(active.highestBid().bidAmount()) + " by "
                    + realty.partyNames().display(active.highestBid().bidder());
            String timing = active.phase() == RealtyBackend.ActiveAuction.Phase.BIDDING
                    ? "bidding ends " + fmtInstant(active.biddingEndsAt())
                    : "payment due " + fmtInstant(active.paymentDeadline()) + " (paid " + fmt(active.amountPaid()) + ")";
            Permissions.info(source, "- " + active.regionId() + " [" + active.phase() + "] minBid="
                    + fmt(active.auction().minBid()) + ", highest=" + highest + ", " + timing);
        }
        return 1;
    }

    private int auctionInfo(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.RegionInfo info = backend.getRegionInfo(ref.id(), ref.worldId());
        FreeholdContractAuctionEntity auction = info.auction();
        if (auction == null) {
            Permissions.info(source, "No active auction on '" + ref.id() + "'.");
            return 1;
        }
        FreeholdContractBid highest = info.highestBid();
        LocalDateTime lastActivity = highest != null ? highest.bidTime() : auction.startDate();
        Permissions.info(source, "Auction on '" + ref.id() + "': auctioneer="
                + realty.partyNames().playerName(auction.auctioneerId()) + ", started " + fmtTime(auction.startDate()));
        Permissions.info(source, "Min bid=" + fmt(auction.minBid()) + ", min step=" + fmt(auction.minStep())
                + ", bidding window=" + DurationFormatter.format(Duration.ofSeconds(auction.biddingDurationSeconds()))
                + ", payment window=" + DurationFormatter.format(Duration.ofSeconds(auction.paymentDurationSeconds())));
        Permissions.info(source, "Bidding ends " + fmtTime(lastActivity.plusSeconds(auction.biddingDurationSeconds()))
                + " unless outbid; payment deadline " + fmtTime(auction.paymentDeadline()));
        Permissions.info(source, "Highest bid: " + (highest == null ? "none"
                : fmt(highest.bidAmount()) + " by " + realty.partyNames().display(highest.bidder())
                + " at " + fmtTime(highest.bidTime())));
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Agents
    // ---------------------------------------------------------------------------------------------

    private int agentInvite(CommandContext<CommandSourceStack> ctx, String regionArg, String playerArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID inviteeId;
        try {
            inviteeId = realty.partyNames().requirePlayer(playerArg);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        ActorContext invitee = ActorContextFactory.forRegion(inviteeId, false, backend, ref.id(), ref.worldId());
        RealtyBackend.InviteAgentResult result = backend.inviteAgent(ref.id(), ref.worldId(), player.getUUID(),
                invitee, Permissions.isAdmin(source));
        switch (result) {
            case RealtyBackend.InviteAgentResult.Success ignored ->
                    Permissions.info(source, "Invited " + realty.partyNames().playerName(inviteeId)
                            + " to be an agent for '" + ref.id() + "'.");
            case RealtyBackend.InviteAgentResult.NoFreeholdContract ignored ->
                    Permissions.error(source, "Region '" + ref.id() + "' has no freehold contract.");
            case RealtyBackend.InviteAgentResult.NotTitleHolder ignored ->
                    Permissions.error(source, "Only the title holder of '" + ref.id() + "' may invite agents.");
            case RealtyBackend.InviteAgentResult.IsTitleHolder ignored ->
                    Permissions.error(source, "The title holder does not need an agent invite.");
            case RealtyBackend.InviteAgentResult.IsAuthority ignored ->
                    Permissions.error(source, realty.partyNames().playerName(inviteeId)
                            + " acts for the authority of '" + ref.id() + "', so they cannot be its agent.");
            case RealtyBackend.InviteAgentResult.AlreadyAgent ignored ->
                    Permissions.error(source, realty.partyNames().playerName(inviteeId) + " is already an agent for '" + ref.id() + "'.");
            case RealtyBackend.InviteAgentResult.AlreadyInvited ignored ->
                    Permissions.error(source, realty.partyNames().playerName(inviteeId) + " already has a pending invite for '" + ref.id() + "'.");
        }
        return 1;
    }

    private int agentAccept(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        ActorContext invitee = ActorContextFactory.forRegion(player, Permissions.isAdmin(source), backend, ref.id(), ref.worldId());
        RealtyBackend.AcceptAgentInviteResult result = backend.acceptAgentInvite(ref.id(), ref.worldId(),
                invitee, Permissions.isAdmin(source));
        switch (result) {
            case RealtyBackend.AcceptAgentInviteResult.Success success -> {
                if (ref.bounds() != null) {
                    RegionOps.addMember(ref.level(), ref.id(), player.getUUID());
                }
                Permissions.info(source, "You are now an agent for '" + ref.id() + "' (invited by "
                        + realty.partyNames().playerName(success.inviterId()) + ").");
            }
            case RealtyBackend.AcceptAgentInviteResult.NotFound ignored ->
                    Permissions.error(source, "You have no pending agent invite for '" + ref.id() + "'.");
            case RealtyBackend.AcceptAgentInviteResult.AlreadyAgent ignored ->
                    Permissions.info(source, "You are already an agent for '" + ref.id() + "'.");
            case RealtyBackend.AcceptAgentInviteResult.IsAuthority ignored ->
                    Permissions.error(source, "You act for the authority of '" + ref.id() + "', so you cannot be its agent.");
            case RealtyBackend.AcceptAgentInviteResult.IsTitleHolder ignored ->
                    Permissions.error(source, "You hold the title to '" + ref.id() + "', so you cannot be its agent.");
        }
        return 1;
    }

    private int agentReject(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.RejectAgentInviteResult result = backend.rejectAgentInvite(ref.id(), ref.worldId(), player.getUUID());
        switch (result) {
            case RealtyBackend.RejectAgentInviteResult.Success success ->
                    Permissions.info(source, "Rejected the agent invite for '" + ref.id() + "' from "
                            + realty.partyNames().playerName(success.inviterId()) + ".");
            case RealtyBackend.RejectAgentInviteResult.NotFound ignored ->
                    Permissions.error(source, "You have no pending agent invite for '" + ref.id() + "'.");
        }
        return 1;
    }

    private int agentWithdraw(CommandContext<CommandSourceStack> ctx, String regionArg, String playerArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID inviteeId;
        try {
            inviteeId = realty.partyNames().requirePlayer(playerArg);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        RealtyBackend.WithdrawAgentInviteResult result = backend.withdrawAgentInvite(ref.id(), ref.worldId(), inviteeId);
        switch (result) {
            case RealtyBackend.WithdrawAgentInviteResult.Success ignored ->
                    Permissions.info(source, "Withdrew the agent invite for " + realty.partyNames().playerName(inviteeId)
                            + " on '" + ref.id() + "'.");
            case RealtyBackend.WithdrawAgentInviteResult.NotFound ignored ->
                    Permissions.error(source, "No pending agent invite for " + realty.partyNames().playerName(inviteeId)
                            + " on '" + ref.id() + "'.");
        }
        return 1;
    }

    private int agentRemove(CommandContext<CommandSourceStack> ctx, String regionArg, String playerArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID auctioneerId;
        try {
            auctioneerId = realty.partyNames().requirePlayer(playerArg);
        } catch (PartyNames.PartyResolutionException failure) {
            Permissions.error(source, failure.getMessage());
            return 0;
        }
        int removed = backend.removeSanctionedAuctioneer(ref.id(), ref.worldId(), auctioneerId, player.getUUID());
        if (removed > 0) {
            if (ref.bounds() != null) {
                RegionOps.removeMember(ref.level(), ref.id(), auctioneerId);
            }
            Permissions.info(source, "Removed " + realty.partyNames().playerName(auctioneerId)
                    + " as an agent for '" + ref.id() + "'.");
        } else {
            Permissions.error(source, "No agent or invite found for " + realty.partyNames().playerName(auctioneerId)
                    + " on '" + ref.id() + "'.");
        }
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Teleport
    // ---------------------------------------------------------------------------------------------

    private int teleport(CommandContext<CommandSourceStack> ctx, String regionArg) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = resolveRegion(source, regionArg, true);
        if (ref == null) {
            return 0;
        }
        WorldGuardBridge.RegionBounds bounds = ref.bounds();
        if (bounds == null) {
            Permissions.error(source, "Region '" + regionArg + "' has no WorldGuard bounds to teleport to.");
            return 0;
        }
        ServerLevel level = ref.level();
        int x = (bounds.minX() + bounds.maxX()) / 2;
        int z = (bounds.minZ() + bounds.maxZ()) / 2;
        int top = Math.min(level.getMaxBuildHeight() - 2, bounds.maxY() + 1);
        int bottom = Math.max(level.getMinBuildHeight(), bounds.minY());
        int y = Math.min(Math.max(player.blockPosition().getY(), bottom), top);
        for (int candidate = top; candidate >= bottom; candidate--) {
            BlockPos pos = new BlockPos(x, candidate, z);
            BlockState state = level.getBlockState(pos);
            if (!state.isAir() && level.getBlockState(pos.above()).isAir() && level.getBlockState(pos.above(2)).isAir()) {
                y = candidate + 1;
                break;
            }
        }
        player.teleportTo(level, x + 0.5, y, z + 0.5, player.getYRot(), player.getXRot());
        Permissions.info(source, "Teleported to region '" + ref.id() + "' at " + (x + 0.5) + ", " + y + ", "
                + (z + 0.5) + " in " + level.dimension().location() + ".");
        return 1;
    }
}
