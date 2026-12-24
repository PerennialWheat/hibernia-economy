package io.github.md5sha256.realty.neoforge;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.ActorContext;
import io.github.md5sha256.realty.api.CurrencyFormatter;
import io.github.md5sha256.realty.api.DurationFormatter;
import io.github.md5sha256.realty.api.FeeLine;
import io.github.md5sha256.realty.api.FeeQuote;
import io.github.md5sha256.realty.api.Money;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.api.RegionState;
import io.github.md5sha256.realty.database.SqlSessionWrapper;
import io.github.md5sha256.realty.database.entity.FreeholdContractAuctionEntity;
import io.github.md5sha256.realty.database.entity.FreeholdContractBid;
import io.github.md5sha256.realty.database.entity.FreeholdContractEntity;
import io.github.md5sha256.realty.database.entity.HistoryEntry;
import io.github.md5sha256.realty.database.entity.InboundOfferView;
import io.github.md5sha256.realty.database.entity.LeaseholdContractEntity;
import io.github.md5sha256.realty.database.entity.OccupancyFilter;
import io.github.md5sha256.realty.database.entity.OutboundOfferView;
import io.github.md5sha256.realty.database.entity.RealtyRegionEntity;
import io.github.md5sha256.realty.database.entity.SearchResultEntity;
import io.github.md5sha256.realty.database.entity.SearchSort;
import io.github.md5sha256.realty.economy.PaymentResult;
import io.github.md5sha256.realty.event.RealtyEvents;
import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.localisation.MessageKeys;
import io.github.md5sha256.realty.party.PartyType;
import io.github.md5sha256.realty.settings.DefaultParties;
import io.github.md5sha256.realty.settings.Settings;
import io.paradaux.treasury.api.TreasuryApi;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The NeoForge {@code /realty} (alias {@code /rl}) command tree. Region/party resolution happens
 * on the server thread; database, Treasury and Business work runs on the database executor and
 * replies/WorldGuard updates are bounced back onto the server thread. Feature groups live in
 * {@link RealtyAdminCommands} and {@link RealtyWorldCommands}.
 */
public final class RealtyCommands {

    private final Realty realty;
    private final RealtyCommandSupport sup;

    public RealtyCommands(@NotNull Realty realty) {
        this.realty = realty;
        this.sup = new RealtyCommandSupport(realty);
    }

    // ---------------------------------------------------------------------------------------------
    // Suggestions
    // ---------------------------------------------------------------------------------------------

    private static final SuggestionProvider<CommandSourceStack> REGION_SUGGESTIONS = (ctx, builder) -> {
        List<String> ids = new ArrayList<>();
        RealtyBackend backend = Realty.backend();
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

    private static final SuggestionProvider<CommandSourceStack> PARTY_SUGGESTIONS = (ctx, builder) -> {
        List<String> suggestions = new ArrayList<>(Arrays.asList(ctx.getSource().getServer().getPlayerNames()));
        suggestions.addAll(List.of("gov:DCGovernment", "gov:", "bus:", "group:", "#"));
        return SharedSuggestionProvider.suggest(suggestions, builder);
    };

    // ---------------------------------------------------------------------------------------------
    // Tree registration
    // ---------------------------------------------------------------------------------------------

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(buildRoot("realty"));
        dispatcher.register(buildRoot("rl"));
    }

    private LiteralArgumentBuilder<CommandSourceStack> buildRoot(String literal) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(literal)
                .executes(this::help)
                .then(Commands.literal("help")
                        .executes(this::help)
                        .then(RealtyCommandSupport.wordArg("category")
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                        List.of("discovery", "tenancy", "ownership", "negotiation", "basics",
                                                "management", "offers", "auctions", "admin", "administration"), b))
                                .executes(this::helpCategory)))
                .then(Commands.literal("version").executes(this::version))
                .then(Commands.literal("reload").executes(this::reload))
                .then(Commands.literal("info")
                        .executes(ctx -> info(ctx, null))
                        .then(regionArg().executes(ctx -> info(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(Commands.literal("list")
                        .executes(ctx -> list(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args").executes(ctx -> list(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("search")
                        .executes(this::searchHelp)
                        .then(Commands.literal("results")
                                .executes(ctx -> searchResults(ctx, ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> searchResults(ctx, RealtyCommandSupport.s(ctx, "args")))))
                        .then(RealtyCommandSupport.greedyArg("query")
                                .executes(ctx -> search(ctx, RealtyCommandSupport.s(ctx, "query")))))
                .then(Commands.literal("history")
                        .then(regionArg()
                                .executes(ctx -> history(ctx, RealtyCommandSupport.s(ctx, "region"), 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> history(ctx, RealtyCommandSupport.s(ctx, "region"),
                                                RealtyCommandSupport.i(ctx, "page"))))))
                .then(Commands.literal("teleport")
                        .then(regionArg().executes(ctx -> teleport(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(createNode("create", false))
                .then(createNode("register", true))
                .then(Commands.literal("delete")
                        .then(regionArg()
                                .executes(ctx -> deleteRegion(ctx, RealtyCommandSupport.s(ctx, "region"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> deleteRegion(ctx, RealtyCommandSupport.s(ctx, "region"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("transfer")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> transferTitleHolder(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("buy")
                        .executes(ctx -> buy(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> buy(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("rent")
                        .executes(ctx -> rent(ctx, null))
                        .then(regionArg().executes(ctx -> rent(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(Commands.literal("unrent")
                        .executes(ctx -> unrent(ctx, null))
                        .then(regionArg().executes(ctx -> unrent(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(Commands.literal("extend")
                        .executes(ctx -> extend(ctx, null))
                        .then(regionArg().executes(ctx -> extend(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(offerNode())
                .then(auctionNode())
                .then(agentNode());
        new RealtyAdminCommands(realty, sup).attach(root);
        new RealtyWorldCommands(realty, sup).attach(root);
        return root;
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> regionArg() {
        return Commands.argument("region", com.mojang.brigadier.arguments.StringArgumentType.word())
                .suggests(REGION_SUGGESTIONS);
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> idArg() {
        return Commands.argument("id", com.mojang.brigadier.arguments.StringArgumentType.word());
    }

    private LiteralArgumentBuilder<CommandSourceStack> createNode(String name, boolean registerExisting) {
        return Commands.literal(name)
                .then(Commands.literal("freehold")
                        .then(idArg()
                                .executes(ctx -> createFreehold(ctx, registerExisting, RealtyCommandSupport.s(ctx, "id"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> createFreehold(ctx, registerExisting,
                                                RealtyCommandSupport.s(ctx, "id"), RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("leasehold")
                        .then(idArg()
                                .executes(ctx -> createLeasehold(ctx, registerExisting, RealtyCommandSupport.s(ctx, "id"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> createLeasehold(ctx, registerExisting,
                                                RealtyCommandSupport.s(ctx, "id"), RealtyCommandSupport.s(ctx, "args"))))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> offerNode() {
        return Commands.literal("offer")
                .then(Commands.literal("send")
                        .then(Commands.argument("price", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> offerSend(ctx, RealtyCommandSupport.d(ctx, "price"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> offerSend(ctx, RealtyCommandSupport.d(ctx, "price"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("inbox").executes(this::offerInbox))
                .then(Commands.literal("outbox").executes(this::offerOutbox))
                .then(Commands.literal("accept")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> offerAccept(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("reject")
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> offerReject(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("rejectall")
                        .executes(ctx -> offerRejectAll(ctx, null))
                        .then(regionArg().executes(ctx -> offerRejectAll(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(Commands.literal("pay")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> offerPay(ctx, RealtyCommandSupport.d(ctx, "amount"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> offerPay(ctx, RealtyCommandSupport.d(ctx, "amount"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("withdraw")
                        .executes(ctx -> offerWithdraw(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> offerWithdraw(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("toggle")
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> offerToggle(ctx, BoolArgumentType.getBool(ctx, "enabled"), null))
                                .then(regionArg().executes(ctx -> offerToggle(ctx,
                                        BoolArgumentType.getBool(ctx, "enabled"), RealtyCommandSupport.s(ctx, "region"))))))
                .then(Commands.literal("list")
                        .executes(ctx -> offerList(ctx, null))
                        .then(regionArg().executes(ctx -> offerList(ctx, RealtyCommandSupport.s(ctx, "region")))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> auctionNode() {
        return Commands.literal("auction")
                .then(Commands.literal("create")
                        .then(regionArg()
                                .executes(ctx -> auctionCreate(ctx, RealtyCommandSupport.s(ctx, "region"), null, null, null, null))
                                .then(Commands.argument("bidDuration", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .executes(ctx -> auctionCreate(ctx, RealtyCommandSupport.s(ctx, "region"),
                                                RealtyCommandSupport.s(ctx, "bidDuration"), null, null, null))
                                        .then(Commands.argument("paymentDuration", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .executes(ctx -> auctionCreate(ctx, RealtyCommandSupport.s(ctx, "region"),
                                                        RealtyCommandSupport.s(ctx, "bidDuration"),
                                                        RealtyCommandSupport.s(ctx, "paymentDuration"), null, null))
                                                .then(Commands.argument("minBid", DoubleArgumentType.doubleArg(0.01))
                                                        .executes(ctx -> auctionCreate(ctx, RealtyCommandSupport.s(ctx, "region"),
                                                                RealtyCommandSupport.s(ctx, "bidDuration"),
                                                                RealtyCommandSupport.s(ctx, "paymentDuration"),
                                                                RealtyCommandSupport.d(ctx, "minBid"), null))
                                                        .then(Commands.argument("minStep", DoubleArgumentType.doubleArg(0.01))
                                                                .executes(ctx -> auctionCreate(ctx, RealtyCommandSupport.s(ctx, "region"),
                                                                        RealtyCommandSupport.s(ctx, "bidDuration"),
                                                                        RealtyCommandSupport.s(ctx, "paymentDuration"),
                                                                        RealtyCommandSupport.d(ctx, "minBid"),
                                                                        RealtyCommandSupport.d(ctx, "minStep")))))))))
                .then(Commands.literal("bid")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> auctionBid(ctx, RealtyCommandSupport.d(ctx, "amount"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> auctionBid(ctx, RealtyCommandSupport.d(ctx, "amount"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("paybid")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01))
                                .executes(ctx -> payInstalment(ctx, true, RealtyCommandSupport.d(ctx, "amount"), ""))
                                .then(RealtyCommandSupport.greedyArg("args")
                                        .executes(ctx -> payInstalment(ctx, true, RealtyCommandSupport.d(ctx, "amount"),
                                                RealtyCommandSupport.s(ctx, "args"))))))
                .then(Commands.literal("cancel")
                        .executes(ctx -> auctionCancel(ctx, ""))
                        .then(RealtyCommandSupport.greedyArg("args")
                                .executes(ctx -> auctionCancel(ctx, RealtyCommandSupport.s(ctx, "args")))))
                .then(Commands.literal("list").executes(this::auctionList))
                .then(Commands.literal("info")
                        .executes(ctx -> auctionInfo(ctx, null))
                        .then(regionArg().executes(ctx -> auctionInfo(ctx, RealtyCommandSupport.s(ctx, "region")))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> agentNode() {
        return Commands.literal("agent")
                .then(Commands.literal("invite")
                        .then(regionArg().then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> agentInvite(ctx, RealtyCommandSupport.s(ctx, "region"),
                                        RealtyCommandSupport.s(ctx, "player"))))))
                .then(Commands.literal("accept")
                        .executes(ctx -> agentAccept(ctx, null))
                        .then(regionArg().executes(ctx -> agentAccept(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(Commands.literal("reject")
                        .executes(ctx -> agentReject(ctx, null))
                        .then(regionArg().executes(ctx -> agentReject(ctx, RealtyCommandSupport.s(ctx, "region")))))
                .then(Commands.literal("withdraw")
                        .then(regionArg().then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> agentWithdraw(ctx, RealtyCommandSupport.s(ctx, "region"),
                                        RealtyCommandSupport.s(ctx, "player"))))))
                .then(Commands.literal("remove")
                        .then(regionArg().then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests(PLAYER_SUGGESTIONS)
                                .executes(ctx -> agentRemove(ctx, RealtyCommandSupport.s(ctx, "region"),
                                        RealtyCommandSupport.s(ctx, "player"))))));
    }

    // ---------------------------------------------------------------------------------------------
    // Basic commands
    // ---------------------------------------------------------------------------------------------

    private int help(CommandContext<CommandSourceStack> ctx) {
        sup.info(ctx.getSource(), MessageKeys.HELP_MAIN);
        if (admin(ctx.getSource())) {
            sup.info(ctx.getSource(), "help.admin-link");
        }
        return 1;
    }

    private static boolean admin(CommandSourceStack source) {
        return Permissions.isAdmin(source) || Permissions.has(source, "realty.command.reload")
                || Permissions.has(source, "realty.command.create.freehold");
    }

    private int helpCategory(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String category = RealtyCommandSupport.s(ctx, "category").toLowerCase(Locale.ROOT);
        switch (category) {
            case "discovery" -> sup.info(source, "help.discovery");
            case "tenancy" -> sup.info(source, "help.tenancy");
            case "ownership" -> {
                sup.info(source, "help.ownership");
                sup.info(source, MessageKeys.HELP_MANAGEMENT);
            }
            case "negotiation" -> {
                sup.info(source, MessageKeys.HELP_OFFERS);
                sup.info(source, MessageKeys.HELP_AUCTIONS);
            }
            case "basics" -> sup.info(source, MessageKeys.HELP_BASICS);
            case "management" -> sup.info(source, MessageKeys.HELP_MANAGEMENT);
            case "offers" -> sup.info(source, MessageKeys.HELP_OFFERS);
            case "auctions" -> sup.info(source, MessageKeys.HELP_AUCTIONS);
            case "admin", "administration" -> sup.info(source,
                    admin(source) ? MessageKeys.HELP_ADMIN : MessageKeys.HELP_UNKNOWN_CATEGORY);
            default -> sup.info(source, MessageKeys.HELP_UNKNOWN_CATEGORY);
        }
        return 1;
    }

    private int version(CommandContext<CommandSourceStack> ctx) {
        sup.plainInfo(ctx.getSource(), "Realty " + Realty.VERSION + " (NeoForge 21.1.268, Java 21)");
        return 1;
    }

    private int reload(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.reload", "reload Realty")) {
            return 0;
        }
        String result = realty.reload();
        sup.plainInfo(source, result);
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Info / list / search / history
    // ---------------------------------------------------------------------------------------------

    private int info(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.RegionInfo info = backend.getRegionInfo(ref.id(), ref.worldId());
        RegionState state = backend.getRegionState(ref.id(), ref.worldId());
        boolean registered = backend.isRegistered(ref.id(), ref.worldId());
        sup.plainInfo(source, "=== Region '" + ref.id() + "' (world " + ref.level().dimension().location()
                + ", id " + ref.worldId() + ") ===");
        if (ref.bounds() != null) {
            WorldGuardBridge.RegionBounds b = ref.bounds();
            sup.plainInfo(source, "WorldGuard: (" + b.minX() + "," + b.minY() + "," + b.minZ() + ") to ("
                    + b.maxX() + "," + b.maxY() + "," + b.maxZ() + "), priority " + b.priority()
                    + (b.parentId() != null ? ", parent " + b.parentId() : ""));
        }
        if (!registered) {
            sup.plainInfo(source, "Realty: not registered" + (state == null ? "" : " (state " + state + ")"));
            return 1;
        }
        sup.plainInfo(source, "State: " + RealtyCommandSupport.stateName(state));
        FreeholdContractEntity freehold = info.freehold();
        if (freehold != null) {
            sup.plainInfo(source, "Freehold: authority=" + realty.partyNames().display(freehold.authority())
                    + ", titleHolder=" + (freehold.titleHolderParty() == null ? "none"
                    : realty.partyNames().display(freehold.titleHolderParty()))
                    + ", price=" + (freehold.price() == null ? "not for sale" : RealtyCommandSupport.fmt(freehold.price()))
                    + ", acceptingOffers=" + freehold.acceptingOffers()
                    + (info.lastSoldPrice() != null ? ", lastSold=" + RealtyCommandSupport.fmt(info.lastSoldPrice()) : ""));
        }
        LeaseholdContractEntity lease = info.leasehold();
        if (lease != null) {
            sup.plainInfo(source, "Leasehold: landlord=" + realty.partyNames().display(lease.landlord())
                    + ", tenant=" + (lease.tenantId() == null ? "none" : realty.partyNames().playerName(lease.tenantId()))
                    + ", price=" + RealtyCommandSupport.fmt(lease.price())
                    + ", period=" + DurationFormatter.format(Duration.ofSeconds(lease.durationSeconds()))
                    + ", acceptingTenants=" + lease.acceptingTenants());
            sup.plainInfo(source, "Lease dates: start=" + RealtyCommandSupport.fmtTime(lease.startDate())
                    + ", end=" + RealtyCommandSupport.fmtTime(lease.endDate())
                    + ", extensions=" + (lease.maxExtensions() == null ? "unlimited"
                    : (lease.currentMaxExtensions() == null ? 0 : lease.currentMaxExtensions()) + "/" + lease.maxExtensions())
                    + (lease.terminationEffectiveDate() != null ? ", terminating "
                    + RealtyCommandSupport.fmtTime(lease.terminationEffectiveDate()) + " by " + lease.terminatedByRole() : ""));
        }
        FreeholdContractAuctionEntity auction = info.auction();
        if (auction != null) {
            FreeholdContractBid highest = info.highestBid();
            sup.plainInfo(source, "Auction: auctioneer=" + realty.partyNames().playerName(auction.auctioneerId())
                    + ", minBid=" + RealtyCommandSupport.fmt(auction.minBid())
                    + ", minStep=" + RealtyCommandSupport.fmt(auction.minStep())
                    + ", highestBid=" + (highest == null ? "none"
                    : RealtyCommandSupport.fmt(highest.bidAmount()) + " by " + realty.partyNames().display(highest.bidder())));
        }
        try {
            List<String> tags = backend.getTagIdsByRegion(ref.id(), ref.worldId());
            if (!tags.isEmpty()) {
                sup.info(source, MessageKeys.INFO_TAGS, Placeholder.unparsed("tags", String.join(", ", tags)));
            }
            String levy = backend.chosenLevy(ref.id(), ref.worldId());
            if (levy != null) {
                sup.plainInfo(source, "Levy: " + levy);
            }
            List<RealtyBackend.FeeListing> fees = backend.listFees(ref.id(), ref.worldId());
            if (!fees.isEmpty()) {
                for (RealtyBackend.FeeListing fee : fees) {
                    Party recipient = fee.recipient() != null ? fee.recipient() : (freehold == null ? null : freehold.authority());
                    sup.info(source, fee.approved() ? MessageKeys.INFO_FEE_ENTRY : MessageKeys.INFO_FEE_ENTRY_PENDING,
                            Placeholder.unparsed("source", fee.source()),
                            Placeholder.unparsed("rate", fee.rate()),
                            Placeholder.unparsed("side", fee.side().name().toLowerCase(Locale.ROOT)),
                            Placeholder.unparsed("recipient", recipient == null ? "-" : realty.partyNames().display(recipient)));
                }
            }
        } catch (RuntimeException ignored) {
            // extra info is best-effort
        }
        return 1;
    }

    private int list(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        String category = null;
        int page = 1;
        for (String token : opts.positional) {
            String lower = token.toLowerCase(Locale.ROOT);
            if (lower.equals("owned") || lower.equals("authority") || lower.equals("landlord") || lower.equals("rented")) {
                category = lower;
            } else {
                try {
                    page = Math.max(1, Integer.parseInt(token));
                } catch (NumberFormatException ignored) {
                    sup.plainFail(source, "Unknown list category '" + token + "'. Use owned, authority, landlord or rented.");
                    return 0;
                }
            }
        }
        Party target;
        if (opts.value("--as") != null) {
            target = sup.resolveParty(source, opts.value("--as"), PartyType.ALL);
            if (target == null) {
                return 0;
            }
            ActorContext actor = realty.actors().of(player.getUUID(), Permissions.has(source, "realty.command.list.others"),
                    List.of(target));
            if (!actor.mayManage(target)) {
                sup.fail(source, MessageKeys.COMMON_NO_PERMISSION);
                return 0;
            }
        } else {
            target = Party.personal(player.getUUID());
        }
        final Party finalTarget = target;
        final String finalCategory = category;
        final int finalPage = page;
        int limit = 10;
        int offset = (finalPage - 1) * limit;
        realty.executors().dbExec().execute(() -> {
            try {
                List<String> lines = new ArrayList<>();
                String header;
                if (finalCategory == null) {
                    RealtyBackend.ListResult result = backend.listRegions(finalTarget, limit, offset);
                    header = "Your regions: owned=" + result.ownedCount() + ", authority=" + result.authorityCount()
                            + ", landlord=" + result.landlordCount() + ", rented=" + result.rentedCount()
                            + " (page " + finalPage + ")";
                    List<RealtyRegionEntity> shown = new ArrayList<>();
                    shown.addAll(result.owned());
                    shown.addAll(result.authority());
                    shown.addAll(result.landlord());
                    shown.addAll(result.rented());
                    for (RealtyRegionEntity region : shown) {
                        lines.add(describeRegion(backend, region));
                    }
                } else {
                    RealtyBackend.SingleCategoryResult result = switch (finalCategory) {
                        case "owned" -> backend.listOwnedRegions(finalTarget, limit, offset);
                        case "authority" -> backend.listAuthorityRegions(finalTarget, limit, offset);
                        case "landlord" -> backend.listLandlordRegions(finalTarget, limit, offset);
                        case "rented" -> backend.listRentedRegions(finalTarget, limit, offset);
                        default -> null;
                    };
                    if (result == null) {
                        realty.mainThread().execute(() -> sup.plainFail(source, "Unknown list category."));
                        return;
                    }
                    header = "Regions (" + finalCategory + "): total " + result.totalCount() + ", page " + finalPage;
                    for (RealtyRegionEntity region : result.regions()) {
                        lines.add(describeRegion(backend, region));
                    }
                }
                String finalHeader = header;
                realty.mainThread().execute(() -> {
                    sup.plainInfo(source, finalHeader);
                    if (lines.isEmpty()) {
                        sup.plainInfo(source, "No regions to show on this page.");
                    }
                    lines.forEach(line -> sup.plainInfo(source, line));
                });
            } catch (RuntimeException failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.LIST_ERROR, failure));
            }
        });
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
        return "- " + region.worldGuardRegionId() + " [" + RealtyCommandSupport.stateName(state) + "]" + price
                + " (world " + region.worldId() + ")";
    }

    private int searchHelp(CommandContext<CommandSourceStack> ctx) {
        sup.plainInfo(ctx.getSource(), "Usage: /realty search <query>  or  /realty search results [--freehold] [--leasehold] [--tags a,b] [--exclude-tags c] [--min-price n] [--max-price n] [--occupancy IGNORE|OCCUPIED|UNOCCUPIED] [--page n]");
        return 1;
    }

    private int search(CommandContext<CommandSourceStack> ctx, String query) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            sup.plainFail(source, "Provide a search query.");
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
            sup.plainInfo(source, "- " + id + " [" + region.state() + "]"
                    + (price.isBlank() ? "" : " price=" + price) + " (world " + region.region().worldId() + ")");
            shown++;
            if (shown >= 20) {
                sup.plainInfo(source, "... (more results not shown)");
                break;
            }
        }
        if (shown == 0) {
            sup.plainInfo(source, "No registered regions match '" + query.trim() + "'.");
        }
        return 1;
    }

    private int searchResults(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs, Set.of("--tags", "--exclude-tags",
                "--min-price", "--max-price", "--occupancy", "--page"));
        boolean includeFreehold = opts.positional.contains("--freehold");
        boolean includeLeasehold = opts.positional.contains("--leasehold");
        // flags handled as positional booleans
        if (!includeFreehold && !includeLeasehold) {
            includeFreehold = true;
            includeLeasehold = true;
        }
        // Re-parse tokens for boolean flags because opts treats unknown --flags as positional
        List<String> tokens = RealtyCommandSupport.tokenize(rawArgs);
        for (String token : tokens) {
            if (token.equals("--freehold")) {
                includeFreehold = true;
            } else if (token.equals("--leasehold")) {
                includeLeasehold = true;
            }
        }
        if (!tokens.contains("--freehold") && !tokens.contains("--leasehold")) {
            includeFreehold = true;
            includeLeasehold = true;
        } else {
            includeFreehold = tokens.contains("--freehold");
            includeLeasehold = tokens.contains("--leasehold");
        }
        List<String> tags = splitCsv(opts.value("--tags"));
        List<String> excluded = splitCsv(opts.value("--exclude-tags"));
        double minPrice = opts.doubleValue("--min-price") == null ? 0 : opts.doubleValue("--min-price");
        double maxPrice = opts.doubleValue("--max-price") == null ? Double.MAX_VALUE : opts.doubleValue("--max-price");
        OccupancyFilter occupancy = OccupancyFilter.UNOCCUPIED;
        String occupancyRaw = opts.value("--occupancy");
        if (occupancyRaw != null) {
            try {
                occupancy = OccupancyFilter.valueOf(occupancyRaw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                sup.plainFail(source, "Invalid occupancy '" + occupancyRaw + "'. Use IGNORE, OCCUPIED or UNOCCUPIED.");
                return 0;
            }
        }
        int page = Math.max(1, opts.intValue("--page") == null ? 1 : opts.intValue("--page"));
        final boolean fFreehold = includeFreehold;
        final boolean fLeasehold = includeLeasehold;
        final OccupancyFilter fOccupancy = occupancy;
        final int limit = 10;
        final int offset = (page - 1) * limit;
        realty.executors().dbExec().execute(() -> {
            try (SqlSessionWrapper session = realty.database().openSession(true)) {
                int total = session.searchMapper().searchCount(fFreehold, fLeasehold, false, null,
                        tags, excluded, false, minPrice, maxPrice, fOccupancy);
                List<SearchResultEntity> results = session.searchMapper().search(fFreehold, fLeasehold, false, null,
                        tags, excluded, false, minPrice, maxPrice, fOccupancy, SearchSort.PRICE_DESC, limit, offset);
                realty.mainThread().execute(() -> {
                    if (total == 0) {
                        sup.info(source, MessageKeys.SEARCH_NO_RESULTS);
                        return;
                    }
                    if (offset >= total) {
                        sup.info(source, MessageKeys.SEARCH_INVALID_PAGE,
                                Placeholder.unparsed("page", String.valueOf(page)),
                                Placeholder.unparsed("total", String.valueOf((total + limit - 1) / limit)));
                        return;
                    }
                    sup.info(source, MessageKeys.SEARCH_HEADER, Placeholder.unparsed("count", String.valueOf(total)));
                    for (SearchResultEntity result : results) {
                        sup.info(source, MessageKeys.SEARCH_ENTRY,
                                Placeholder.unparsed("region", result.worldGuardRegionId()),
                                Placeholder.unparsed("type", result.contractType()),
                                Placeholder.unparsed("price", result.price() == null ? "-" : RealtyCommandSupport.fmt(result.price())));
                    }
                    int pages = (total + limit - 1) / limit;
                    sup.plainInfo(source, "Page " + page + " of " + pages);
                });
            } catch (RuntimeException failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.SEARCH_ERROR, failure));
            }
        });
        return 1;
    }

    private static @Nullable List<String> splitCsv(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out.isEmpty() ? null : out;
    }

    private int history(CommandContext<CommandSourceStack> ctx, String regionArg, int page) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        int limit = 10;
        int safePage = Math.max(1, page);
        RealtyBackend.HistoryResult result = backend.searchHistory(ref.id(), ref.worldId(), null, null, null,
                limit, (safePage - 1) * limit);
        if (result.entries().isEmpty()) {
            sup.plainInfo(source, "No history for region '" + ref.id() + "'"
                    + (result.totalCount() > 0 ? " on page " + safePage + " (total " + result.totalCount() + ")" : "") + ".");
            return 1;
        }
        sup.plainInfo(source, "History for '" + ref.id() + "' (total " + result.totalCount() + ", page " + safePage + ")");
        for (HistoryEntry entry : result.entries()) {
            if (entry instanceof HistoryEntry.Freehold freehold) {
                sup.plainInfo(source, "- " + RealtyCommandSupport.fmtTime(freehold.eventTime()) + " " + freehold.eventType()
                        + " buyer=" + (freehold.buyer() == null ? "-" : realty.partyNames().display(freehold.buyer()))
                        + " price=" + RealtyCommandSupport.fmt(freehold.price())
                        + " authority=" + realty.partyNames().display(freehold.authority()));
            } else if (entry instanceof HistoryEntry.Leasehold leasehold) {
                sup.plainInfo(source, "- " + RealtyCommandSupport.fmtTime(leasehold.eventTime()) + " " + leasehold.eventType()
                        + " tenant=" + (leasehold.tenantId() == null ? "-" : realty.partyNames().playerName(leasehold.tenantId()))
                        + " price=" + (leasehold.price() == null ? "-" : RealtyCommandSupport.fmt(leasehold.price()))
                        + " duration=" + (leasehold.durationSeconds() == null ? "-"
                        : DurationFormatter.format(Duration.ofSeconds(leasehold.durationSeconds())))
                        + " landlord=" + realty.partyNames().display(leasehold.landlord()));
            } else if (entry instanceof HistoryEntry.Agent agent) {
                sup.plainInfo(source, "- " + RealtyCommandSupport.fmtTime(agent.eventTime()) + " " + agent.eventType()
                        + " agent=" + realty.partyNames().playerName(agent.agentId())
                        + " actor=" + realty.partyNames().playerName(agent.actorId()));
            }
        }
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Create / register / delete
    // ---------------------------------------------------------------------------------------------

    private int createFreehold(CommandContext<CommandSourceStack> ctx, boolean registerExisting, String id, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        String node = registerExisting ? "realty.command.register.freehold" : "realty.command.create.freehold";
        if (!Permissions.require(source, node, registerExisting ? "register freeholds" : "create freeholds")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        if (!RegionOps.worldGuardAvailable()) {
            sup.plainFail(source, "WorldGuard is not installed; cannot create or register regions.");
            return 0;
        }
        if (!WorldGuardBridge.isValidId(id)) {
            sup.fail(source, MessageKeys.CREATE_INVALID_NAME, Placeholder.unparsed("region", id));
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs,
                Set.of("--price", "--authority", "--titleholder"));
        Double price = opts.doubleValue("--price");
        String authorityName = opts.value("--authority");
        String titleholderName = opts.value("--titleholder");
        // Legacy positional form: <price> [authority]
        for (String token : opts.positional) {
            if (price == null) {
                try {
                    price = Double.parseDouble(token);
                    continue;
                } catch (NumberFormatException ignored) {
                    // treat as authority
                }
            }
            if (authorityName == null) {
                authorityName = token;
            }
        }
        if (price != null && price <= 0) {
            sup.plainFail(source, "Price must be positive.");
            return 0;
        }
        DefaultParties defaults = realty.defaultParties();
        Party authority;
        if (authorityName != null) {
            authority = sup.resolveParty(source, authorityName, PartyType.ALL);
            if (authority == null) {
                return 0;
            }
        } else if (defaults.freeholdAuthority() != null) {
            authority = defaults.freeholdAuthority();
        } else {
            authority = sup.resolveParty(source, realty.config().defaults().freeholdAuthority(), PartyType.ALL);
            if (authority == null) {
                return 0;
            }
        }
        Party titleholder = null;
        if (titleholderName != null) {
            if (!titleholderName.equalsIgnoreCase("none") && !titleholderName.equalsIgnoreCase("clear")) {
                titleholder = sup.resolveParty(source, titleholderName, PartyType.ALL);
                if (titleholder == null) {
                    return 0;
                }
            }
        } else if (defaults.freeholdTitleholderUnresolved()) {
            sup.fail(source, MessageKeys.ERROR_DEFAULT_PARTY_UNRESOLVED, Placeholder.unparsed("role", "titleholder"));
            return 0;
        } else {
            titleholder = defaults.freeholdTitleholder();
        }
        ServerLevel level = player.serverLevel();
        UUID worldId = RegionOps.worldId(level);
        WorldGuardBridge.RegionBounds existing = WorldGuardBridge.region(level, id);
        boolean createdWorldGuard = false;
        if (registerExisting) {
            if (existing == null) {
                sup.fail(source, MessageKeys.CREATE_ERROR,
                        Placeholder.unparsed("error", "No WorldGuard region named '" + id + "' exists in this world."));
                return 0;
            }
        } else {
            if (existing != null) {
                sup.fail(source, MessageKeys.CREATE_REGION_EXISTS, Placeholder.unparsed("region", id));
                return 0;
            }
            int[] box = selectionBox(player);
            try {
                if (!WorldGuardBridge.createCuboid(level, id, box[0], box[1], box[2], box[3], box[4], box[5])) {
                    sup.fail(source, MessageKeys.CREATE_ERROR,
                            Placeholder.unparsed("error", "WorldGuard could not create region '" + id + "'."));
                    return 0;
                }
                createdWorldGuard = true;
            } catch (Throwable failure) {
                sup.failError(source, MessageKeys.CREATE_ERROR, failure);
                return 0;
            }
        }
        boolean success;
        try {
            success = backend.createFreehold(id, worldId, price, authority, titleholder);
        } catch (RuntimeException failure) {
            rollbackCreatedWorldGuard(createdWorldGuard, level, id);
            sup.failError(source, MessageKeys.CREATE_ERROR, failure);
            return 0;
        }
        if (!success) {
            rollbackCreatedWorldGuard(createdWorldGuard, level, id);
            sup.fail(source, MessageKeys.CREATE_ALREADY_REGISTERED, Placeholder.unparsed("region", id));
            return 0;
        }
        Party finalTitleholder = titleholder;
        realty.mainThread().execute(() -> {
            if (finalTitleholder != null) {
                applyTitleOwners(level, id, finalTitleholder);
                if (refExists(level, id)) {
                    updateChildLandlords(level, id, backend, finalTitleholder);
                }
            }
            realty.profiles().redrawRegion(id, worldId);
        });
        sup.info(source, registerExisting ? MessageKeys.REGISTER_FREEHOLD_SUCCESS : MessageKeys.CREATE_FREEHOLD_SUCCESS,
                Placeholder.unparsed("region", id));
        return 1;
    }

    private int createLeasehold(CommandContext<CommandSourceStack> ctx, boolean registerExisting, String id, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        String node = registerExisting ? "realty.command.register.leasehold" : "realty.command.create.leasehold";
        if (!Permissions.require(source, node, registerExisting ? "register leaseholds" : "create leaseholds")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        if (!RegionOps.worldGuardAvailable()) {
            sup.plainFail(source, "WorldGuard is not installed; cannot create or register regions.");
            return 0;
        }
        if (!WorldGuardBridge.isValidId(id)) {
            sup.fail(source, MessageKeys.CREATE_INVALID_NAME, Placeholder.unparsed("region", id));
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs,
                Set.of("--price", "--duration", "--maxrenewals", "--max-renewals", "--landlord"));
        Double price = opts.doubleValue("--price");
        String durationArg = opts.value("--duration");
        Integer maxRenewals = opts.intValue("--maxrenewals");
        if (maxRenewals == null) {
            maxRenewals = opts.intValue("--max-renewals");
        }
        String landlordName = opts.value("--landlord");
        for (String token : opts.positional) {
            if (price == null) {
                try {
                    price = Double.parseDouble(token);
                    continue;
                } catch (NumberFormatException ignored) {
                    // next
                }
            }
            if (durationArg == null) {
                durationArg = token;
                continue;
            }
            if (maxRenewals == null) {
                try {
                    maxRenewals = Integer.parseInt(token);
                    continue;
                } catch (NumberFormatException ignored) {
                    // next
                }
            }
            if (landlordName == null) {
                landlordName = token;
            }
        }
        double finalPrice = price != null ? price : realty.config().defaults().leaseholdPrice();
        long durationSeconds;
        try {
            durationSeconds = durationArg != null ? RealtyCommandSupport.parseDurationSeconds(durationArg)
                    : realty.config().defaults().leaseholdDurationSeconds();
        } catch (IllegalArgumentException failure) {
            sup.fail(source, MessageKeys.CREATE_ERROR, Placeholder.unparsed("error", failure.getMessage()));
            return 0;
        }
        int finalMaxRenewals = maxRenewals != null ? maxRenewals : realty.config().defaults().maxRenewals();
        if (finalPrice <= 0 || durationSeconds <= 0 || finalMaxRenewals < -1) {
            sup.fail(source, MessageKeys.CREATE_ERROR,
                    Placeholder.unparsed("error", "Price and duration must be positive; max renewals must be -1 or more."));
            return 0;
        }
        var capRefusal = ExtensionCap.of(source).refusal(messages(), finalMaxRenewals);
        if (capRefusal.isPresent()) {
            sup.info(source, capRefusal.get());
            return 0;
        }
        DefaultParties defaults = realty.defaultParties();
        Party landlord;
        if (landlordName != null) {
            landlord = sup.resolveParty(source, landlordName, PartyType.ALL);
            if (landlord == null) {
                return 0;
            }
        } else if (defaults.leaseholdLandlord() != null) {
            landlord = defaults.leaseholdLandlord();
        } else {
            landlord = sup.resolveParty(source, realty.config().defaults().leaseholdLandlord(), PartyType.ALL);
            if (landlord == null) {
                return 0;
            }
        }
        ServerLevel level = player.serverLevel();
        UUID worldId = RegionOps.worldId(level);
        WorldGuardBridge.RegionBounds existing = WorldGuardBridge.region(level, id);
        boolean createdWorldGuard = false;
        if (registerExisting) {
            if (existing == null) {
                sup.fail(source, MessageKeys.CREATE_ERROR,
                        Placeholder.unparsed("error", "No WorldGuard region named '" + id + "' exists in this world."));
                return 0;
            }
        } else {
            if (existing != null) {
                sup.fail(source, MessageKeys.CREATE_REGION_EXISTS, Placeholder.unparsed("region", id));
                return 0;
            }
            int[] box = selectionBox(player);
            try {
                if (!WorldGuardBridge.createCuboid(level, id, box[0], box[1], box[2], box[3], box[4], box[5])) {
                    sup.fail(source, MessageKeys.CREATE_ERROR,
                            Placeholder.unparsed("error", "WorldGuard could not create region '" + id + "'."));
                    return 0;
                }
                createdWorldGuard = true;
            } catch (Throwable failure) {
                sup.failError(source, MessageKeys.CREATE_ERROR, failure);
                return 0;
            }
        }
        boolean success;
        try {
            success = backend.createLeasehold(id, worldId, finalPrice, durationSeconds, finalMaxRenewals, landlord);
        } catch (RuntimeException failure) {
            rollbackCreatedWorldGuard(createdWorldGuard, level, id);
            sup.failError(source, MessageKeys.CREATE_ERROR, failure);
            return 0;
        }
        if (!success) {
            rollbackCreatedWorldGuard(createdWorldGuard, level, id);
            sup.fail(source, MessageKeys.CREATE_ALREADY_REGISTERED, Placeholder.unparsed("region", id));
            return 0;
        }
        realty.mainThread().execute(() -> realty.profiles().redrawRegion(id, worldId));
        sup.info(source, registerExisting ? MessageKeys.REGISTER_RENTAL_SUCCESS : MessageKeys.CREATE_LEASEHOLD_SUCCESS,
                Placeholder.unparsed("region", id));
        return 1;
    }

    private boolean refExists(ServerLevel level, String id) {
        return WorldGuardBridge.region(level, id) != null;
    }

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
            realty.logger().log(java.util.logging.Level.WARNING,
                    "Could not remove WorldGuard region '" + id + "' after failed registration", failure);
        }
    }

    private int deleteRegion(CommandContext<CommandSourceStack> ctx, String regionArg, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.require(source, "realty.command.delete", "delete regions")) {
            return 0;
        }
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        boolean includeWorldGuard = opts.includeWorldGuard;
        if (!opts.positional.isEmpty()) {
            includeWorldGuard = includeWorldGuard || Boolean.parseBoolean(opts.positional.get(0));
        }
        if (includeWorldGuard && !Permissions.require(source, "realty.command.delete.includeworldguard",
                "delete WorldGuard regions")) {
            return 0;
        }
        try {
            if (!includeWorldGuard && RegionOps.worldGuardAvailable() && ref.bounds() != null) {
                var access = backend.plotAccess(ref.id(), ref.worldId());
                for (UUID recorded : access.recorded()) {
                    WorldGuardBridge.removeMember(ref.level(), ref.id(), recorded);
                }
                if (access.titleHolder() != null && !(access.titleHolder() instanceof Party.Personal)) {
                    WorldGuardBridge.setOwners(ref.level(), ref.id(), Set.of(), Set.of());
                }
            }
            int deleted = backend.deleteRegion(ref.id(), ref.worldId());
            if (deleted <= 0) {
                sup.fail(source, MessageKeys.DELETE_NOT_REGISTERED, Placeholder.unparsed("region", ref.id()));
                return 0;
            }
            boolean removedWorldGuard = false;
            if (includeWorldGuard && ref.bounds() != null && RegionOps.worldGuardAvailable()) {
                try {
                    removedWorldGuard = WorldGuardBridge.remove(ref.level(), ref.id());
                } catch (Throwable failure) {
                    realty.logger().log(java.util.logging.Level.WARNING,
                            "Deleted region '" + ref.id() + "' from Realty but failed to remove it from WorldGuard", failure);
                    sup.fail(source, MessageKeys.DELETE_WORLDGUARD_SAVE_ERROR,
                            Placeholder.unparsed("error", String.valueOf(failure.getMessage())));
                }
            } else if (ref.bounds() != null && RegionOps.worldGuardAvailable()
                    && realty.regionProfiles().hasAnyProfile()) {
                try {
                    WorldGuardBridge.applyFlags(ref.level(), ref.id(), 0, Map.of(), realty.logger());
                } catch (Throwable ignored) {
                    // best-effort flag cleanup
                }
            }
            realty.events().fire(new RealtyEvents.RegionDeleted(ref));
            sup.info(source, MessageKeys.DELETE_SUCCESS);
            return 1;
        } catch (Throwable failure) {
            sup.failError(source, MessageKeys.DELETE_ERROR, failure);
            return 0;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Transfer
    // ---------------------------------------------------------------------------------------------

    private int transferTitleHolder(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        List<String> tokens = RealtyCommandSupport.tokenize(rawArgs);
        if (tokens.isEmpty()) {
            sup.plainFail(source, "Usage: /realty transfer <party> [region]");
            return 0;
        }
        String partyArg = tokens.get(0);
        String regionArg = tokens.size() > 1 ? tokens.get(1) : null;
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        Party newHolder = sup.resolveParty(source, partyArg, PartyType.ALL);
        if (newHolder == null) {
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        boolean bypass = Permissions.has(source, "realty.command.transfer.others") || Permissions.isAdmin(source);
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = player == null ? ActorContext.console()
                        : realty.actors().forRegion(player.getUUID(), bypass, ref, newHolder);
                if (!actor.bypass() && newHolder instanceof Party.Account || newHolder instanceof Party.Group) {
                    if (!actor.mayReassign(newHolder)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.TRANSFER_NOT_ALLOWED_TO_GIVE,
                                Placeholder.unparsed("party", realty.partyNames().display(newHolder))));
                        return;
                    }
                }
                RealtyBackend.SetTitleHolderResult result = backend.transferTitleHolder(ref.id(), ref.worldId(),
                        newHolder, actor);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.SetTitleHolderResult.Success success -> {
                            if (ref.bounds() != null) {
                                applyTitleOwners(ref.level(), ref.id(), newHolder);
                                updateChildLandlords(ref.level(), ref.id(), backend, newHolder);
                            }
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            sup.info(source, MessageKeys.TRANSFER_SUCCESS,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("titleholder", realty.partyNames().display(newHolder)));
                        }
                        case RealtyBackend.SetTitleHolderResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.TRANSFER_NO_FREEHOLD_CONTRACT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.NotAuthorized ignored ->
                                sup.fail(source, MessageKeys.TRANSFER_NO_PERMISSION);
                        case RealtyBackend.SetTitleHolderResult.NoChange ignored ->
                                sup.fail(source, MessageKeys.TRANSFER_ALREADY_TITLEHOLDER,
                                        Placeholder.unparsed("titleholder", realty.partyNames().display(newHolder)),
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.SaleInPayment ignored ->
                                sup.fail(source, MessageKeys.TRANSFER_SALE_IN_PAYMENT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.SetTitleHolderResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.TRANSFER_UPDATE_FAILED,
                                        Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.TRANSFER_ERROR, failure));
            }
        });
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Buy / rent / unrent / extend
    // ---------------------------------------------------------------------------------------------

    private int buy(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = realty.economy();
        if (economy == null || !economy.available()) {
            sup.plainFail(source, "Treasury's economy API is not available.");
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        String asArg = opts.value("--as");
        Double confirmedTotal = opts.doubleValue("--confirm");
        realty.executors().dbExec().execute(() -> {
            try {
                Party buyer;
                ActorContext actor;
                String typedAs = null;
                if (asArg != null) {
                    PartyResolverHolder resolved = resolvePartyForAsync(asArg, playerId);
                    if (resolved.error != null) {
                        realty.mainThread().execute(() -> sup.plainFail(source, resolved.error));
                        return;
                    }
                    buyer = resolved.party;
                    if (buyer instanceof Party.Personal personal && !personal.playerUuid().equals(playerId)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ANOTHER_PLAYER));
                        return;
                    }
                    actor = realty.actors().forRegion(playerId, false, ref, buyer);
                    if (!actor.maySpend(buyer)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                Placeholder.unparsed("party", realty.partyNames().display(buyer))));
                        return;
                    }
                    typedAs = resolved.typed;
                } else {
                    buyer = Party.personal(playerId);
                    actor = realty.actors().forRegion(playerId, false, ref, buyer);
                }
                FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
                if (freehold != null && freehold.price() != null) {
                    FeeQuote quote = backend.previewFees(ref.id(), ref.worldId(), buyer, freehold.price());
                    if (!quote.lines().isEmpty()) {
                        double total = quote.buyerTotal();
                        boolean confirmed = confirmedTotal != null && Money.cents(confirmedTotal) == Money.cents(total);
                        if (!confirmed) {
                            int buyerPlots = backend.listOwnedRegions(buyer, 1, 0).totalCount();
                            String confirmCommand = "/realty buy " + ref.id()
                                    + (typedAs == null ? "" : " --as " + typedAs)
                                    + " --confirm " + Money.format(total);
                            Component breakdown = messages().messageFor(MessageKeys.FEES_BREAKDOWN_HEADER_BUY,
                                            Placeholder.unparsed("region", ref.id()),
                                            Placeholder.unparsed("price", CurrencyFormatter.format(quote.price())))
                                    .append(Component.newline())
                                    .append(FeeQuoteFormatter.breakdown(quote, buyerPlots, messages(),
                                            party -> realty.partyNames().display(party)))
                                    .append(Component.newline())
                                    .append(messages().commandLink(MessageKeys.BUY_CONFIRM_FEES, confirmCommand));
                            boolean changed = confirmedTotal != null;
                            realty.mainThread().execute(() -> {
                                if (changed) {
                                    sup.info(source, messages().messageFor(MessageKeys.BUY_TOTAL_CHANGED)
                                            .append(Component.newline()).append(breakdown));
                                } else {
                                    sup.info(source, breakdown);
                                }
                            });
                            return;
                        }
                    }
                }
                boolean bypassConflict = Permissions.has(source, "realty.bypass.conflict-of-interest");
                RealtyBackend.BuyResult result = backend.executeBuy(ref.id(), ref.worldId(), actor, buyer, bypassConflict);
                Party finalBuyer = buyer;
                ActorContext finalActor = actor;
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.BuyResult.Success success -> {
                            completeBuy(source, player, backend, economy, ref, finalBuyer, finalActor, success);
                        }
                        case RealtyBackend.BuyResult.NotAuthorizedToSpend ignored ->
                                sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                        Placeholder.unparsed("party", realty.partyNames().display(finalBuyer)));
                        case RealtyBackend.BuyResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.BUY_NO_FREEHOLD_CONTRACT,
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.BuyResult.NotForFreehold ignored ->
                                sup.fail(source, MessageKeys.BUY_NOT_FOR_SALE, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.BuyResult.IsAuthority ignored -> sup.fail(source, MessageKeys.BUY_IS_AUTHORITY);
                        case RealtyBackend.BuyResult.IsTitleHolder ignored ->
                                sup.fail(source, MessageKeys.BUY_IS_TITLE_HOLDER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.BuyResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.BUY_TRANSFER_FAILED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.BUY_ERROR, failure));
            }
        });
        return 1;
    }

    private record PartyResolverHolder(@Nullable Party party, @Nullable String typed, @Nullable String error) {
    }

    /** Resolves a party off the server thread and returns a refusal sentence rather than sending it. */
    private PartyResolverHolder resolvePartyForAsync(String raw, @Nullable UUID sender) {
        var resolver = realty.partyResolver();
        if (resolver == null) {
            return new PartyResolverHolder(null, null, "Party resolution is not ready yet.");
        }
        var parsed = io.github.md5sha256.realty.party.PartyName.parse(raw);
        if (parsed instanceof io.github.md5sha256.realty.party.PartyRefusal refusal) {
            return new PartyResolverHolder(null, null, describeRefusal(refusal));
        }
        if (!(parsed instanceof io.github.md5sha256.realty.party.PartyName name)) {
            return new PartyResolverHolder(null, null, "Invalid party name '" + raw + "'.");
        }
        var resolution = resolver.resolve(name, PartyType.ALL, sender);
        if (resolution instanceof io.github.md5sha256.realty.party.PartyResolver.Resolution.Resolved resolved) {
            return new PartyResolverHolder(resolved.party(), resolved.name().typed(), null);
        }
        if (resolution instanceof io.github.md5sha256.realty.party.PartyRefusal refusal) {
            return new PartyResolverHolder(null, null, describeRefusal(refusal));
        }
        return new PartyResolverHolder(null, null, "Could not resolve party '" + raw + "'.");
    }

    private String describeRefusal(io.github.md5sha256.realty.party.PartyRefusal refusal) {
        StringBuilder text = new StringBuilder(refusal.messageKey()).append(": ").append(refusal.name());
        refusal.placeholders().forEach((k, v) -> text.append(" ").append(k).append("=").append(v));
        return text.toString();
    }

    private void completeBuy(CommandSourceStack source, ServerPlayer player, RealtyBackend backend,
                             EconomyService economy, RegionOps.RegionRef ref, Party buyer, ActorContext actor,
                             RealtyBackend.BuyResult.Success success) {
        UUID placedBy = player.getUUID();
        Party seller = success.titleHolder() != null ? success.titleHolder() : success.authority();
        FeeQuote fees = success.fees();
        double owed = fees.buyerTotal();
        if (owed > 0) {
            double balance = economy.balance(buyer);
            if (balance + 0.0001 < owed) {
                backend.rollbackBuy(ref.id(), ref.worldId(), buyer, success);
                sup.fail(source, MessageKeys.BUY_INSUFFICIENT_FUNDS,
                        Placeholder.unparsed("price", CurrencyFormatter.format(owed)),
                        Placeholder.unparsed("balance", CurrencyFormatter.format(balance)));
                return;
            }
            List<Payment> payments = new ArrayList<>();
            payments.add(new Payment(seller, fees.sellerReceives(), "Plot Purchase: " + ref.id()));
            for (FeeLine line : fees.lines()) {
                payments.add(new Payment(line.recipient(), line.amount(),
                        "Plot Purchase fee (" + line.source() + "): " + ref.id()));
            }
            List<Payment> made = new ArrayList<>();
            for (Payment payment : payments) {
                if (payment.amount <= 0) {
                    continue;
                }
                PaymentResult outcome = economy.transfer(buyer, payment.to, payment.amount, payment.memo, placedBy);
                if (outcome instanceof PaymentResult.Failure failure) {
                    reversePayments(economy, buyer, placedBy, ref.id(), made);
                    backend.rollbackBuy(ref.id(), ref.worldId(), buyer, success);
                    sup.fail(source, MessageKeys.BUY_PAYMENT_FAILED,
                            Placeholder.unparsed("error", failure.errorMessage()));
                    return;
                }
                made.add(payment);
            }
        }
        try {
            backend.recordBuyFees(ref.id(), ref.worldId(), buyer, placedBy, seller, fees);
        } catch (RuntimeException failure) {
            realty.logger().log(java.util.logging.Level.SEVERE, "The buy of " + ref.id() + " by " + buyer
                    + " was paid, but its fees could not be recorded", failure);
        }
        if (ref.bounds() != null) {
            applyTitleOwners(ref.level(), ref.id(), buyer);
            updateChildLandlords(ref.level(), ref.id(), backend, buyer);
        }
        realty.profiles().redrawRegion(ref.id(), ref.worldId());
        realty.events().fire(new RealtyEvents.RegionBought(ref, buyer, placedBy, success.titleHolder(), success.price()));
        sup.info(source, MessageKeys.BUY_SUCCESS,
                Placeholder.unparsed("price", CurrencyFormatter.format(success.price())),
                Placeholder.unparsed("region", ref.id()));
    }

    private record Payment(Party to, double amount, String memo) {
    }

    private void reversePayments(EconomyService economy, Party buyer, UUID buyerId, String regionId, List<Payment> made) {
        for (int index = made.size() - 1; index >= 0; index--) {
            Payment payment = made.get(index);
            PaymentResult reversal = economy.transfer(payment.to, buyer, payment.amount,
                    "Plot Purchase reversal: " + regionId, buyerId);
            if (reversal instanceof PaymentResult.Failure failure) {
                realty.logger().severe("A failed buy of " + regionId + " could not be reversed (" + failure.errorMessage()
                        + "): " + realty.partyNames().display(payment.to) + " still holds "
                        + RealtyCommandSupport.fmt(payment.amount) + " paid by " + buyerId + ". Return it by hand.");
            }
        }
    }

    private int rent(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = realty.economy();
        if (economy == null || !economy.available()) {
            sup.plainFail(source, "Treasury's economy API is not available.");
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID tenantId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                RealtyBackend.RentResult result = backend.rentRegion(ref.id(), ref.worldId(), tenantId);
                switch (result) {
                    case RealtyBackend.RentResult.Success success -> {
                        double price = success.price();
                        if (price > 0) {
                            double balance = economy.balance(Party.personal(tenantId));
                            if (balance + 0.0001 < price) {
                                backend.rollbackRent(ref.id(), ref.worldId(), tenantId, success);
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.RENT_INSUFFICIENT_FUNDS,
                                        Placeholder.unparsed("price", CurrencyFormatter.format(price)),
                                        Placeholder.unparsed("balance", CurrencyFormatter.format(balance))));
                                return;
                            }
                            PaymentResult payment = economy.transfer(Party.personal(tenantId), success.landlord(), price,
                                    "Rental Payment: " + ref.id(), tenantId);
                            if (payment instanceof PaymentResult.Failure failure) {
                                backend.rollbackRent(ref.id(), ref.worldId(), tenantId, success);
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.RENT_PAYMENT_FAILED,
                                        Placeholder.unparsed("error", failure.errorMessage())));
                                return;
                            }
                        }
                        realty.mainThread().execute(() -> {
                            if (ref.bounds() != null) {
                                RegionOps.syncOwner(ref.level(), ref.id(), tenantId);
                            }
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            realty.events().fire(new RealtyEvents.RegionRented(ref, Party.personal(tenantId),
                                    success.landlord(), price, tenantId));
                            sup.info(source, MessageKeys.RENT_SUCCESS,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("price", CurrencyFormatter.format(price)),
                                    Placeholder.unparsed("duration", DurationFormatter.format(
                                            Duration.ofSeconds(success.durationSeconds()))));
                        });
                    }
                    case RealtyBackend.RentResult.NoLeaseholdContract ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.RENT_NO_LEASEHOLD_CONTRACT,
                                    Placeholder.unparsed("region", ref.id())));
                    case RealtyBackend.RentResult.AlreadyOccupied ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.RENT_ALREADY_OCCUPIED,
                                    Placeholder.unparsed("region", ref.id())));
                    case RealtyBackend.RentResult.NotAcceptingTenants ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.RENT_NOT_ACCEPTING_TENANTS,
                                    Placeholder.unparsed("region", ref.id())));
                    case RealtyBackend.RentResult.UpdateFailed ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.RENT_UPDATE_FAILED,
                                    Placeholder.unparsed("region", ref.id())));
                }
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.RENT_ERROR, failure));
            }
        });
        return 1;
    }

    private int unrent(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = realty.economy();
        if (economy == null || !economy.available()) {
            sup.plainFail(source, "Treasury's economy API is not available.");
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID tenantId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                RealtyBackend.UnrentResult result = backend.unrentRegion(ref.id(), ref.worldId(), tenantId);
                switch (result) {
                    case RealtyBackend.UnrentResult.Success success -> {
                        double refund = success.refund();
                        if (refund > 0) {
                            PaymentResult payment = economy.transfer(success.landlord(), Party.personal(success.tenantId()),
                                    refund, "Early Lease Termination Refund: " + ref.id(), tenantId);
                            if (payment instanceof PaymentResult.Failure failure) {
                                backend.rollbackUnrent(ref.id(), ref.worldId(), tenantId, success);
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.UNRENT_REFUND_FAILED,
                                        Placeholder.unparsed("error", failure.errorMessage())));
                                return;
                            }
                        }
                        realty.mainThread().execute(() -> {
                            if (ref.bounds() != null) {
                                RegionOps.syncOwner(ref.level(), ref.id(), null);
                            }
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            realty.events().fire(new RealtyEvents.RegionUnrented(ref, Party.personal(success.tenantId()),
                                    success.landlord(), refund, tenantId));
                            sup.info(source, MessageKeys.UNRENT_SUCCESS,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("refund", CurrencyFormatter.format(refund)));
                        });
                    }
                    case RealtyBackend.UnrentResult.NoLeaseholdContract ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.UNRENT_NO_LEASEHOLD_CONTRACT,
                                    Placeholder.unparsed("region", ref.id())));
                    case RealtyBackend.UnrentResult.Terminating ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.UNRENT_TERMINATING,
                                    Placeholder.unparsed("region", ref.id())));
                    case RealtyBackend.UnrentResult.UpdateFailed ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.UNRENT_NOT_TENANT,
                                    Placeholder.unparsed("region", ref.id())));
                }
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.UNRENT_ERROR, failure));
            }
        });
        return 1;
    }

    private int extend(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = realty.economy();
        if (economy == null || !economy.available()) {
            sup.plainFail(source, "Treasury's economy API is not available.");
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID tenantId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                RealtyBackend.RenewLeaseholdResult result = backend.renewLeasehold(ref.id(), ref.worldId(), tenantId);
                switch (result) {
                    case RealtyBackend.RenewLeaseholdResult.Success success -> {
                        double price = success.price();
                        if (price > 0) {
                            double balance = economy.balance(Party.personal(tenantId));
                            if (balance + 0.0001 < price) {
                                backend.rollbackRenewLeasehold(ref.id(), ref.worldId(), tenantId, success);
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.EXTEND_INSUFFICIENT_FUNDS,
                                        Placeholder.unparsed("price", CurrencyFormatter.format(price)),
                                        Placeholder.unparsed("balance", CurrencyFormatter.format(balance))));
                                return;
                            }
                            PaymentResult payment = economy.transfer(Party.personal(tenantId), success.landlord(), price,
                                    "Lease Extension Payment: " + ref.id(), tenantId);
                            if (payment instanceof PaymentResult.Failure failure) {
                                backend.rollbackRenewLeasehold(ref.id(), ref.worldId(), tenantId, success);
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.EXTEND_PAYMENT_FAILED,
                                        Placeholder.unparsed("error", failure.errorMessage())));
                                return;
                            }
                        }
                        realty.mainThread().execute(() -> {
                            realty.profiles().redrawRegion(ref.id(), ref.worldId());
                            sup.info(source, MessageKeys.EXTEND_SUCCESS,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("price", CurrencyFormatter.format(price)));
                        });
                    }
                    case RealtyBackend.RenewLeaseholdResult.NoLeaseholdContract ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.EXTEND_NO_LEASEHOLD_CONTRACT,
                                    Placeholder.unparsed("region", ref.id())));
                    case RealtyBackend.RenewLeaseholdResult.NoExtensionsRemaining ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.EXTEND_NO_EXTENSIONS,
                                    Placeholder.unparsed("region", ref.id())));
                    case RealtyBackend.RenewLeaseholdResult.Terminating ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.EXTEND_TERMINATING,
                                    Placeholder.unparsed("region", ref.id())));
                    case RealtyBackend.RenewLeaseholdResult.UpdateFailed ignored ->
                            realty.mainThread().execute(() -> sup.fail(source, MessageKeys.EXTEND_NOT_TENANT,
                                    Placeholder.unparsed("region", ref.id())));
                }
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.EXTEND_ERROR, failure));
            }
        });
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Offers
    // ---------------------------------------------------------------------------------------------

    private int offerSend(CommandContext<CommandSourceStack> ctx, double price, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                Party offerer;
                ActorContext actor;
                if (opts.value("--as") != null) {
                    PartyResolverHolder resolved = resolvePartyForAsync(opts.value("--as"), playerId);
                    if (resolved.error != null) {
                        realty.mainThread().execute(() -> sup.plainFail(source, resolved.error));
                        return;
                    }
                    offerer = resolved.party;
                    if (offerer instanceof Party.Personal personal && !personal.playerUuid().equals(playerId)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ANOTHER_PLAYER));
                        return;
                    }
                    actor = realty.actors().forRegion(playerId, false, ref, offerer);
                    if (!actor.maySpend(offerer)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                Placeholder.unparsed("party", realty.partyNames().display(offerer))));
                        return;
                    }
                } else {
                    offerer = Party.personal(playerId);
                    actor = realty.actors().forRegion(playerId, false, ref, offerer);
                }
                boolean bypassConflict = Permissions.has(source, "realty.bypass.conflict-of-interest");
                RealtyBackend.OfferResult result = backend.placeOffer(ref.id(), ref.worldId(), actor, offerer, price,
                        bypassConflict);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.OfferResult.Success ignored -> {
                            FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
                            Party titleHolder = freehold == null ? null : freehold.titleHolderParty();
                            realty.events().fire(new RealtyEvents.OfferPlaced(ref, offerer, titleHolder, price));
                            Component placed = messages().messageFor(MessageKeys.OFFER_SUCCESS,
                                    Placeholder.unparsed("price", CurrencyFormatter.format(price)),
                                    Placeholder.unparsed("region", ref.id()));
                            sup.info(source, placed);
                        }
                        case RealtyBackend.OfferResult.NotAuthorizedToSpend ignored ->
                                sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                        Placeholder.unparsed("party", realty.partyNames().display(offerer)));
                        case RealtyBackend.OfferResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.OFFER_NO_FREEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.OfferResult.NotAcceptingOffers ignored ->
                                sup.fail(source, MessageKeys.OFFER_NOT_ACCEPTING, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.OfferResult.IsOwner ignored ->
                                sup.fail(source, MessageKeys.OFFER_IS_OWNER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.OfferResult.AlreadyHasOffer ignored ->
                                sup.fail(source, MessageKeys.OFFER_ALREADY_HAS_OFFER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.OfferResult.AuctionExists ignored ->
                                sup.fail(source, MessageKeys.OFFER_AUCTION_EXISTS, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.OfferResult.InsertFailed ignored ->
                                sup.fail(source, MessageKeys.OFFER_INSERT_FAILED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.OfferResult.Cancelled ignored ->
                                sup.fail(source, MessageKeys.COMMON_ACTION_CANCELLED);
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.OFFER_ERROR, failure));
            }
        });
        return 1;
    }

    private int offerInbox(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forEveryParty(playerId);
                List<InboundOfferView> offers = backend.listInboundOffers(actor.manages());
                realty.mainThread().execute(() -> {
                    if (offers.isEmpty()) {
                        sup.info(source, MessageKeys.OFFERS_INBOUND_NO_OFFERS);
                        return;
                    }
                    sup.info(source, MessageKeys.OFFERS_INBOUND_HEADER);
                    for (InboundOfferView offer : offers) {
                        String status = offer.accepted()
                                ? "Accepted - Paid " + String.format("%.2f", offer.currentPayment()) + " / "
                                + String.format("%.2f", offer.offerPrice())
                                : "Pending";
                        Party self = Party.personal(playerId);
                        String key = self.equals(offer.titleHolder())
                                ? MessageKeys.OFFERS_INBOUND_ENTRY : MessageKeys.OFFERS_INBOUND_ENTRY_HELD_BY;
                        sup.info(source, key,
                                Placeholder.unparsed("holder", offer.titleHolder() == null ? ""
                                        : realty.partyNames().display(offer.titleHolder())),
                                Placeholder.unparsed("region", offer.worldGuardRegionId()),
                                Placeholder.unparsed("player", realty.partyNames().display(offer.offerer())),
                                Placeholder.unparsed("price", String.format("%.2f", offer.offerPrice())),
                                Placeholder.unparsed("date", offer.offerTime().format(
                                        io.github.md5sha256.realty.api.DateTimeFormatters.DATE_TIME)),
                                Placeholder.unparsed("status", status));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.OFFERS_INBOUND_ERROR, failure));
            }
        });
        return 1;
    }

    private int offerOutbox(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forEveryParty(playerId);
                List<OutboundOfferView> offers = backend.listOutboundOffers(actor.manages());
                realty.mainThread().execute(() -> {
                    if (offers.isEmpty()) {
                        sup.info(source, MessageKeys.OFFERS_LIST_NO_OFFERS);
                        return;
                    }
                    sup.info(source, MessageKeys.OFFERS_LIST_HEADER);
                    Party self = Party.personal(playerId);
                    for (OutboundOfferView offer : offers) {
                        String status = offer.accepted()
                                ? "Accepted - Paid " + String.format("%.2f",
                                offer.currentPayment() == null ? 0 : offer.currentPayment()) + " / "
                                + String.format("%.2f", offer.offerPrice())
                                + " (remaining: " + String.format("%.2f",
                                offer.offerPrice() - (offer.currentPayment() == null ? 0 : offer.currentPayment())) + ")"
                                : "Pending";
                        String key = offer.offerer().equals(self)
                                ? MessageKeys.OFFERS_LIST_ENTRY : MessageKeys.OFFERS_LIST_ENTRY_AS;
                        sup.info(source, key,
                                Placeholder.unparsed("party", realty.partyNames().display(offer.offerer())),
                                Placeholder.unparsed("region", offer.worldGuardRegionId()),
                                Placeholder.unparsed("price", String.format("%.2f", offer.offerPrice())),
                                Placeholder.unparsed("date", offer.offerTime().format(
                                        io.github.md5sha256.realty.api.DateTimeFormatters.DATE_TIME)),
                                Placeholder.unparsed("status", status));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.OFFERS_LIST_ERROR, failure));
            }
        });
        return 1;
    }

    private int offerAccept(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        List<String> tokens = RealtyCommandSupport.tokenize(rawArgs);
        if (tokens.isEmpty()) {
            sup.plainFail(source, "Usage: /realty offer accept <party> [region]");
            return 0;
        }
        String offererArg = tokens.get(0);
        String regionArg = tokens.size() > 1 ? tokens.get(1) : null;
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        Party offerer = sup.resolveParty(source, offererArg, PartyType.ALL);
        if (offerer == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, Permissions.isAdmin(source), ref);
                RealtyBackend.AcceptOfferResult result = backend.acceptOffer(ref.id(), ref.worldId(), actor, offerer);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.AcceptOfferResult.Success success -> {
                            sup.info(source, MessageKeys.ACCEPT_OFFER_SUCCESS,
                                    Placeholder.unparsed("player", realty.partyNames().display(offerer)),
                                    Placeholder.unparsed("region", ref.id()));
                            realty.events().fire(new RealtyEvents.OfferAccepted(ref,
                                    new RealtyBackend.Placed(offerer, success.placedBy()), success.price(),
                                    success.totalDue(), success.paymentDeadline()));
                        }
                        case RealtyBackend.AcceptOfferResult.Cancelled ignored ->
                                sup.fail(source, MessageKeys.COMMON_ACTION_CANCELLED);
                        case RealtyBackend.AcceptOfferResult.NotSanctioned ignored ->
                                sup.fail(source, MessageKeys.ACCEPT_OFFER_NOT_SANCTIONED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.AcceptOfferResult.NoOffer ignored ->
                                sup.fail(source, MessageKeys.ACCEPT_OFFER_NO_OFFER,
                                        Placeholder.unparsed("player", realty.partyNames().display(offerer)),
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.AcceptOfferResult.AuctionExists ignored ->
                                sup.fail(source, MessageKeys.ACCEPT_OFFER_AUCTION_EXISTS, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.AcceptOfferResult.AlreadyAccepted ignored ->
                                sup.fail(source, MessageKeys.ACCEPT_OFFER_ALREADY_ACCEPTED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.AcceptOfferResult.InsertFailed ignored ->
                                sup.fail(source, MessageKeys.ACCEPT_OFFER_INSERT_FAILED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.AcceptOfferResult.NoHoldingAccount ignored ->
                                sup.fail(source, MessageKeys.OFFER_NO_HOLDING_ACCOUNT);
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.ACCEPT_OFFER_ERROR, failure));
            }
        });
        return 1;
    }

    private int offerReject(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        List<String> tokens = RealtyCommandSupport.tokenize(rawArgs);
        if (tokens.isEmpty()) {
            sup.plainFail(source, "Usage: /realty offer reject <party> [region]");
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, tokens.size() > 1 ? tokens.get(1) : null, false);
        if (ref == null) {
            return 0;
        }
        Party offerer = sup.resolveParty(source, tokens.get(0), PartyType.ALL);
        if (offerer == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, Permissions.isAdmin(source), ref);
                RealtyBackend.RejectOfferResult result = backend.rejectOffer(ref.id(), ref.worldId(), actor, offerer);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.RejectOfferResult.Success success -> {
                            sup.info(source, MessageKeys.REJECT_OFFER_SUCCESS,
                                    Placeholder.unparsed("player", realty.partyNames().display(offerer)),
                                    Placeholder.unparsed("region", ref.id()));
                            realty.events().fire(new RealtyEvents.OfferRejected(ref, success.offerer()));
                        }
                        case RealtyBackend.RejectOfferResult.NotSanctioned ignored ->
                                sup.fail(source, MessageKeys.REJECT_OFFER_NOT_SANCTIONED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.RejectOfferResult.NoOffer ignored ->
                                sup.fail(source, MessageKeys.REJECT_OFFER_NO_OFFER,
                                        Placeholder.unparsed("player", realty.partyNames().display(offerer)),
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.RejectOfferResult.OfferAccepted ignored ->
                                sup.fail(source, MessageKeys.REJECT_OFFER_ACCEPTED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.REJECT_OFFER_ERROR, failure));
            }
        });
        return 1;
    }

    private int offerRejectAll(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, Permissions.isAdmin(source), ref);
                RealtyBackend.RejectAllOffersResult result = backend.rejectAllOffers(ref.id(), ref.worldId(), actor);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.RejectAllOffersResult.Success success -> {
                            sup.info(source, MessageKeys.REJECT_OFFER_ALL_SUCCESS,
                                    Placeholder.unparsed("count", String.valueOf(success.offerers().size())),
                                    Placeholder.unparsed("region", ref.id()));
                            for (RealtyBackend.Placed placed : success.offerers()) {
                                realty.events().fire(new RealtyEvents.OfferRejected(ref, placed));
                            }
                        }
                        case RealtyBackend.RejectAllOffersResult.NotSanctioned ignored ->
                                sup.fail(source, MessageKeys.REJECT_OFFER_NOT_SANCTIONED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.RejectAllOffersResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.REJECT_OFFER_NO_FREEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.RejectAllOffersResult.OfferAccepted ignored ->
                                sup.fail(source, MessageKeys.REJECT_OFFER_ACCEPTED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.REJECT_OFFER_ERROR, failure));
            }
        });
        return 1;
    }

    private int offerWithdraw(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                Party offerer;
                ActorContext actor;
                if (opts.value("--as") != null) {
                    PartyResolverHolder resolved = resolvePartyForAsync(opts.value("--as"), playerId);
                    if (resolved.error != null) {
                        realty.mainThread().execute(() -> sup.plainFail(source, resolved.error));
                        return;
                    }
                    offerer = resolved.party;
                    actor = realty.actors().forRegion(playerId, false, ref, offerer);
                } else {
                    offerer = Party.personal(playerId);
                    actor = realty.actors().forRegion(playerId, false, ref, offerer);
                }
                RealtyBackend.WithdrawOfferResult result = backend.withdrawOffer(ref.id(), ref.worldId(), actor, offerer);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.WithdrawOfferResult.NotAuthorizedToSpend ignored ->
                                sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                        Placeholder.unparsed("party", realty.partyNames().display(offerer)));
                        case RealtyBackend.WithdrawOfferResult.Success ignored -> {
                            sup.info(source, MessageKeys.WITHDRAW_OFFER_SUCCESS, Placeholder.unparsed("region", ref.id()));
                            FreeholdContractEntity freehold = backend.getFreeholdContract(ref.id(), ref.worldId());
                            realty.events().fire(new RealtyEvents.OfferWithdrawn(ref, offerer,
                                    freehold == null ? null : freehold.titleHolderParty()));
                        }
                        case RealtyBackend.WithdrawOfferResult.NoOffer ignored ->
                                sup.fail(source, MessageKeys.WITHDRAW_OFFER_NO_OFFER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.WithdrawOfferResult.OfferAccepted ignored ->
                                sup.fail(source, MessageKeys.WITHDRAW_OFFER_ACCEPTED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.WITHDRAW_OFFER_ERROR, failure));
            }
        });
        return 1;
    }

    private int offerPay(CommandContext<CommandSourceStack> ctx, double amount, String rawArgs) {
        return payInstalment(ctx, false, amount, rawArgs);
    }

    private int offerToggle(CommandContext<CommandSourceStack> ctx, boolean accepting, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                boolean bypass = Permissions.has(source, "realty.command.offer.toggle.bypass");
                ActorContext actor = realty.actors().forRegion(playerId, bypass, ref);
                RealtyBackend.ToggleOffersResult result = backend.toggleOffers(ref.id(), ref.worldId(), actor, accepting);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.ToggleOffersResult.Success success ->
                                sup.info(source, MessageKeys.TOGGLE_OFFERS_SUCCESS,
                                        Placeholder.unparsed("region", ref.id()),
                                        Placeholder.unparsed("state", success.acceptingOffers() ? "yes" : "no"));
                        case RealtyBackend.ToggleOffersResult.NoChange ignored ->
                                sup.info(source, MessageKeys.TOGGLE_OFFERS_NO_CHANGE,
                                        Placeholder.unparsed("region", ref.id()),
                                        Placeholder.unparsed("state", accepting ? "yes" : "no"));
                        case RealtyBackend.ToggleOffersResult.NotSanctioned ignored ->
                                sup.fail(source, MessageKeys.TOGGLE_OFFERS_NOT_SANCTIONED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ToggleOffersResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.TOGGLE_OFFERS_NO_FREEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.ToggleOffersResult.UpdateFailed ignored ->
                                sup.fail(source, MessageKeys.TOGGLE_OFFERS_UPDATE_FAILED, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.TOGGLE_OFFERS_ERROR, failure));
            }
        });
        return 1;
    }

    private int offerList(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = player == null ? ActorContext.console()
                        : realty.actors().forRegion(player.getUUID(), Permissions.isAdmin(source), ref);
                List<RealtyBackend.Placed> offerers = backend.listOfferers(ref.id(), ref.worldId(), actor);
                realty.mainThread().execute(() -> {
                    if (offerers.isEmpty()) {
                        sup.info(source, MessageKeys.OFFERS_LIST_NO_OFFERS);
                        return;
                    }
                    for (RealtyBackend.Placed placed : offerers) {
                        sup.plainInfo(source, "- " + realty.partyNames().display(placed.party())
                                + " (placed by " + realty.partyNames().playerName(placed.placedBy()) + ")");
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.OFFERS_LIST_ERROR, failure));
            }
        });
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Instalments (offer pay / auction paybid)
    // ---------------------------------------------------------------------------------------------

    private int payInstalment(CommandContext<CommandSourceStack> ctx, boolean auction, double amount, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        EconomyService economy = realty.economy();
        if (economy == null || !economy.available()) {
            sup.plainFail(source, "Treasury's economy API is not available.");
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        double rounded = Money.cents(amount);
        if (rounded <= 0) {
            sup.fail(source, MessageKeys.PAY_INVALID_AMOUNT);
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                Party payer;
                ActorContext actor;
                if (opts.value("--as") != null) {
                    PartyResolverHolder resolved = resolvePartyForAsync(opts.value("--as"), playerId);
                    if (resolved.error != null) {
                        realty.mainThread().execute(() -> sup.plainFail(source, resolved.error));
                        return;
                    }
                    payer = resolved.party;
                    if (payer instanceof Party.Personal personal && !personal.playerUuid().equals(playerId)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ANOTHER_PLAYER));
                        return;
                    }
                    actor = realty.actors().forRegion(playerId, false, ref, payer);
                    if (!actor.maySpend(payer)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                Placeholder.unparsed("party", realty.partyNames().display(payer))));
                        return;
                    }
                } else {
                    payer = Party.personal(playerId);
                    actor = realty.actors().forRegion(playerId, false, ref, payer);
                }
                if (auction) {
                    RealtyBackend.PayBidResult result = backend.payBid(ref.id(), ref.worldId(), actor, payer, rounded);
                    switch (result) {
                        case RealtyBackend.PayBidResult.NotAuthorizedToSpend ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                        Placeholder.unparsed("party", realty.partyNames().display(payer))));
                        case RealtyBackend.PayBidResult.Success success ->
                                settleInstalment(source, player, backend, economy, ref, true, payer, rounded,
                                        success.oldRules(), success.authority(), success.titleHolder(), false,
                                        success.remaining());
                        case RealtyBackend.PayBidResult.FullyPaid paid ->
                                settleInstalment(source, player, backend, economy, ref, true, payer, rounded,
                                        paid.oldRules(), paid.authority(), paid.titleHolder(), true, 0);
                        case RealtyBackend.PayBidResult.NoPaymentRecord ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_BID_NO_PAYMENT_RECORD,
                                        Placeholder.unparsed("region", ref.id())));
                        case RealtyBackend.PayBidResult.PaymentExpired ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_BID_PAYMENT_EXPIRED,
                                        Placeholder.unparsed("region", ref.id())));
                        case RealtyBackend.PayBidResult.ExceedsAmountOwed owed ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_BID_EXCEEDS_OWED,
                                        Placeholder.unparsed("amount", CurrencyFormatter.format(rounded)),
                                        Placeholder.unparsed("owed", CurrencyFormatter.format(owed.amountOwed())),
                                        Placeholder.unparsed("region", ref.id())));
                        case RealtyBackend.PayBidResult.PaymentInProgress ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_HOLDING_PAUSED,
                                        Placeholder.unparsed("region", ref.id())));
                        case RealtyBackend.PayBidResult.InvalidAmount ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_INVALID_AMOUNT));
                    }
                } else {
                    RealtyBackend.PayOfferResult result = backend.payOffer(ref.id(), ref.worldId(), actor, payer, rounded);
                    switch (result) {
                        case RealtyBackend.PayOfferResult.NotAuthorizedToSpend ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                        Placeholder.unparsed("party", realty.partyNames().display(payer))));
                        case RealtyBackend.PayOfferResult.Success success ->
                                settleInstalment(source, player, backend, economy, ref, false, payer, rounded,
                                        success.oldRules(), success.authority(), success.titleHolder(), false,
                                        success.remaining());
                        case RealtyBackend.PayOfferResult.FullyPaid paid ->
                                settleInstalment(source, player, backend, economy, ref, false, payer, rounded,
                                        paid.oldRules(), paid.authority(), paid.titleHolder(), true, 0);
                        case RealtyBackend.PayOfferResult.NoPaymentRecord ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_OFFER_NO_PAYMENT_RECORD,
                                        Placeholder.unparsed("region", ref.id())));
                        case RealtyBackend.PayOfferResult.PaymentExpired ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_OFFER_PAYMENT_EXPIRED,
                                        Placeholder.unparsed("region", ref.id())));
                        case RealtyBackend.PayOfferResult.ExceedsAmountOwed owed ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_OFFER_EXCEEDS_OWED,
                                        Placeholder.unparsed("amount", CurrencyFormatter.format(rounded)),
                                        Placeholder.unparsed("owed", CurrencyFormatter.format(owed.amountOwed())),
                                        Placeholder.unparsed("region", ref.id())));
                        case RealtyBackend.PayOfferResult.PaymentInProgress ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_HOLDING_PAUSED,
                                        Placeholder.unparsed("region", ref.id())));
                        case RealtyBackend.PayOfferResult.InvalidAmount ignored ->
                                realty.mainThread().execute(() -> sup.fail(source, MessageKeys.PAY_INVALID_AMOUNT));
                    }
                }
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source,
                        auction ? MessageKeys.PAY_BID_ERROR : MessageKeys.PAY_OFFER_ERROR, failure));
            }
        });
        return 1;
    }

    private void settleInstalment(CommandSourceStack source, ServerPlayer player, RealtyBackend backend,
                                  EconomyService economy, RegionOps.RegionRef ref, boolean auction, Party payer,
                                  double amount, boolean oldRules, Party authority, @Nullable Party titleHolder,
                                  boolean fullyPaid, double remaining) {
        UUID payerId = player.getUUID();
        realty.mainThread().execute(() -> {
            Party recipient;
            if (oldRules) {
                recipient = titleHolder != null ? titleHolder : authority;
            } else {
                if (!economy.holdingUsable()) {
                    rollbackInstalment(backend, ref, auction, payer, amount);
                    sup.fail(source, MessageKeys.PAY_HOLDING_PAUSED, Placeholder.unparsed("region", ref.id()));
                    return;
                }
                Party holdingParty = economy.holding().party().orElse(null);
                if (holdingParty == null) {
                    rollbackInstalment(backend, ref, auction, payer, amount);
                    sup.fail(source, MessageKeys.PAY_HOLDING_PAUSED, Placeholder.unparsed("region", ref.id()));
                    return;
                }
                recipient = holdingParty;
            }
            double balance = economy.balance(payer);
            if (balance + 0.0001 < amount) {
                rollbackInstalment(backend, ref, auction, payer, amount);
                sup.fail(source, auction ? MessageKeys.PAY_BID_INSUFFICIENT_FUNDS : MessageKeys.PAY_OFFER_INSUFFICIENT_FUNDS,
                        Placeholder.unparsed("balance", CurrencyFormatter.format(balance)));
                return;
            }
            String memo = (auction ? "Auction Bid Payment: " : "Offer Payment: ") + ref.id();
            PaymentResult payment = economy.transfer(payer, recipient, amount, memo, payerId);
            if (payment instanceof PaymentResult.Failure failure) {
                rollbackInstalment(backend, ref, auction, payer, amount);
                sup.fail(source, auction ? MessageKeys.PAY_BID_PAYMENT_FAILED : MessageKeys.PAY_OFFER_PAYMENT_FAILED,
                        Placeholder.unparsed("error", failure.errorMessage()));
                return;
            }
            boolean confirmed = auction
                    ? backend.confirmPayBid(ref.id(), ref.worldId(), payer, payerId, amount, oldRules)
                    : backend.confirmPayOffer(ref.id(), ref.worldId(), payer, payerId, amount, oldRules);
            if (!confirmed) {
                sup.fail(source, MessageKeys.COMMON_ERROR,
                        Placeholder.unparsed("error", "Payment taken but the sale ended before it could be recorded."));
                return;
            }
            if (!fullyPaid) {
                sup.info(source, auction ? MessageKeys.PAY_BID_SUCCESS : MessageKeys.PAY_OFFER_SUCCESS,
                        Placeholder.unparsed("amount", CurrencyFormatter.format(amount)),
                        Placeholder.unparsed("region", ref.id()),
                        Placeholder.unparsed("total", CurrencyFormatter.format(amount)),
                        Placeholder.unparsed("due", CurrencyFormatter.format(amount + remaining)),
                        Placeholder.unparsed("remaining", CurrencyFormatter.format(remaining)),
                        Deadlines.placeholder(messages(), realty.config().settings().dateFormat(), (LocalDateTime) null));
                return;
            }
            boolean finalized = auction
                    ? backend.finalizeBidPurchase(ref.id(), ref.worldId(), payer)
                    : backend.finalizeOfferPurchase(ref.id(), ref.worldId(), payer);
            if (!finalized) {
                sup.info(source, MessageKeys.PAY_FINALIZE_PENDING, Placeholder.unparsed("region", ref.id()));
                return;
            }
            if (ref.bounds() != null) {
                applyTitleOwners(ref.level(), ref.id(), payer);
                updateChildLandlords(ref.level(), ref.id(), backend, payer);
            }
            realty.profiles().redrawRegion(ref.id(), ref.worldId());
            if (!oldRules) {
                var settlement = economy.settlement();
                if (settlement != null) {
                    settlement.payOutDue();
                    settlement.retryRefunds();
                }
            }
            realty.events().fire(new RealtyEvents.OwnershipTransferred(ref, payer, payerId, titleHolder,
                    auction ? "auction" : "offer"));
            sup.info(source, auction ? MessageKeys.PAY_BID_TRANSFER_SUCCESS : MessageKeys.PAY_OFFER_TRANSFER_SUCCESS,
                    Placeholder.unparsed("region", ref.id()));
        });
    }

    private static void rollbackInstalment(RealtyBackend backend, RegionOps.RegionRef ref, boolean auction,
                                           Party payer, double amount) {
        try {
            if (auction) {
                backend.rollbackPayBid(ref.id(), ref.worldId(), payer, amount);
            } else {
                backend.rollbackPayOffer(ref.id(), ref.worldId(), payer, amount);
            }
        } catch (RuntimeException ignored) {
            // The pending instalment is reported as stuck by the backend.
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Auctions
    // ---------------------------------------------------------------------------------------------

    private int auctionCreate(CommandContext<CommandSourceStack> ctx, String regionArg, @Nullable String bidDurationArg,
                              @Nullable String paymentDurationArg, @Nullable Double minBidArg, @Nullable Double minStepArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        long bidSeconds;
        long paymentSeconds;
        try {
            bidSeconds = bidDurationArg == null ? realty.config().auction().bidDurationSeconds()
                    : RealtyCommandSupport.parseDurationSeconds(bidDurationArg);
            paymentSeconds = paymentDurationArg == null ? realty.config().auction().paymentDurationSeconds()
                    : RealtyCommandSupport.parseDurationSeconds(paymentDurationArg);
        } catch (IllegalArgumentException failure) {
            sup.fail(source, MessageKeys.AUCTION_ERROR, Placeholder.unparsed("error", failure.getMessage()));
            return 0;
        }
        double minBid = minBidArg != null ? minBidArg : realty.config().auction().defaultMinBid();
        double minStep = minStepArg != null ? minStepArg : realty.config().auction().defaultMinStep();
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = realty.actors().forRegion(playerId, Permissions.isAdmin(source), ref);
                RealtyBackend.CreateAuctionResult result = backend.createAuction(ref.id(), ref.worldId(), actor,
                        bidSeconds, paymentSeconds, minBid, minStep);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.CreateAuctionResult.Success ignored ->
                                sup.info(source, MessageKeys.AUCTION_SUCCESS, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.CreateAuctionResult.Cancelled ignored ->
                                sup.fail(source, MessageKeys.COMMON_ACTION_CANCELLED);
                        case RealtyBackend.CreateAuctionResult.NotSanctioned ignored ->
                                sup.fail(source, MessageKeys.AUCTION_NOT_SANCTIONED, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.CreateAuctionResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.AUCTION_NO_FREEHOLD_CONTRACT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.CreateAuctionResult.OffersExist ignored ->
                                sup.fail(source, MessageKeys.AUCTION_OFFERS_EXIST, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.AUCTION_ERROR, failure));
            }
        });
        return 1;
    }

    private int auctionBid(CommandContext<CommandSourceStack> ctx, double amount, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                Party bidder;
                ActorContext actor;
                if (opts.value("--as") != null) {
                    PartyResolverHolder resolved = resolvePartyForAsync(opts.value("--as"), playerId);
                    if (resolved.error != null) {
                        realty.mainThread().execute(() -> sup.plainFail(source, resolved.error));
                        return;
                    }
                    bidder = resolved.party;
                    if (bidder instanceof Party.Personal personal && !personal.playerUuid().equals(playerId)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ANOTHER_PLAYER));
                        return;
                    }
                    actor = realty.actors().forRegion(playerId, false, ref, bidder);
                    if (!actor.maySpend(bidder)) {
                        realty.mainThread().execute(() -> sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                Placeholder.unparsed("party", realty.partyNames().display(bidder))));
                        return;
                    }
                } else {
                    bidder = Party.personal(playerId);
                    actor = realty.actors().forRegion(playerId, false, ref, bidder);
                }
                boolean bypassConflict = Permissions.has(source, "realty.bypass.conflict-of-interest");
                RealtyBackend.BidResult result = backend.performBid(ref.id(), ref.worldId(), actor, bidder, amount,
                        bypassConflict);
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.BidResult.Success success -> {
                            sup.info(source, MessageKeys.BID_SUCCESS,
                                    Placeholder.unparsed("amount", CurrencyFormatter.format(amount)),
                                    Placeholder.unparsed("region", ref.id()));
                            realty.events().fire(new RealtyEvents.AuctionBidPlaced(ref, amount, success.previousBidder()));
                        }
                        case RealtyBackend.BidResult.NotAuthorizedToSpend ignored ->
                                sup.fail(source, MessageKeys.BUY_AS_NOT_ALLOWED,
                                        Placeholder.unparsed("party", realty.partyNames().display(bidder)));
                        case RealtyBackend.BidResult.Cancelled ignored -> sup.fail(source, MessageKeys.COMMON_ACTION_CANCELLED);
                        case RealtyBackend.BidResult.NoAuction ignored -> sup.fail(source, MessageKeys.BID_NO_AUCTION);
                        case RealtyBackend.BidResult.IsOwner ignored ->
                                sup.fail(source, MessageKeys.BID_IS_OWNER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.BidResult.BidTooLowMinimum r ->
                                sup.fail(source, MessageKeys.BID_TOO_LOW_MINIMUM,
                                        Placeholder.unparsed("amount", CurrencyFormatter.format(r.minBid())));
                        case RealtyBackend.BidResult.BidTooLowCurrent r ->
                                sup.fail(source, MessageKeys.BID_TOO_LOW_CURRENT,
                                        Placeholder.unparsed("amount", CurrencyFormatter.format(r.currentHighest())));
                        case RealtyBackend.BidResult.AlreadyHighestBidder ignored ->
                                sup.fail(source, MessageKeys.BID_ALREADY_HIGHEST);
                        case RealtyBackend.BidResult.BiddingClosed ignored ->
                                sup.fail(source, MessageKeys.BID_BIDDING_CLOSED);
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.BID_ERROR, failure));
            }
        });
        return 1;
    }

    private int auctionCancel(CommandContext<CommandSourceStack> ctx, String rawArgs) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RealtyCommandSupport.Opts opts = RealtyCommandSupport.opts(rawArgs);
        RegionOps.RegionRef ref = sup.resolveRegion(source, opts.region(), false);
        if (ref == null) {
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext actor = player == null ? ActorContext.console()
                        : realty.actors().forRegion(player.getUUID(),
                        Permissions.has(source, "realty.command.auction.cancel.others"), ref);
                RealtyBackend.CancelAuctionResult result = backend.cancelAuction(ref.id(), ref.worldId(), actor);
                realty.mainThread().execute(() -> {
                    if (result.notAuthorized()) {
                        sup.fail(source, MessageKeys.CANCEL_AUCTION_NO_PERMISSION, Placeholder.unparsed("region", ref.id()));
                    } else if (result.deleted() == 0) {
                        sup.fail(source, MessageKeys.CANCEL_AUCTION_NO_AUCTION);
                    } else {
                        sup.info(source, MessageKeys.CANCEL_AUCTION_SUCCESS, Placeholder.unparsed("region", ref.id()));
                        realty.events().fire(new RealtyEvents.AuctionCancelled(ref, result.bidders()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.CANCEL_AUCTION_ERROR, failure));
            }
        });
        return 1;
    }

    private int auctionList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        realty.executors().dbExec().execute(() -> {
            try {
                List<RealtyBackend.ActiveAuction> auctions = backend.listActiveAuctions();
                realty.mainThread().execute(() -> {
                    if (auctions.isEmpty()) {
                        sup.plainInfo(source, "No active auctions.");
                        return;
                    }
                    for (RealtyBackend.ActiveAuction auction : auctions) {
                        FreeholdContractBid highest = auction.highestBid();
                        sup.plainInfo(source, "- " + auction.regionId() + " [" + auction.phase() + "]"
                                + " minBid=" + RealtyCommandSupport.fmt(auction.auction().minBid())
                                + " highest=" + (highest == null ? "none" : RealtyCommandSupport.fmt(highest.bidAmount())
                                + " by " + realty.partyNames().display(highest.bidder()))
                                + (auction.paymentDeadline() != null
                                ? " deadline=" + RealtyCommandSupport.fmtInstant(auction.paymentDeadline()) : ""));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.AUCTION_INFO_ERROR, failure));
            }
        });
        return 1;
    }

    private int auctionInfo(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.RegionInfo info = backend.getRegionInfo(ref.id(), ref.worldId());
        FreeholdContractAuctionEntity auction = info.auction();
        if (auction == null) {
            sup.info(source, MessageKeys.AUCTION_INFO_NO_AUCTION, Placeholder.unparsed("region", ref.id()));
            return 1;
        }
        FreeholdContractBid highest = info.highestBid();
        sup.info(source, MessageKeys.AUCTION_INFO_HEADER, Placeholder.unparsed("region", ref.id()));
        sup.plainInfo(source, "Auctioneer: " + realty.partyNames().display(auction.auctioneerId())
                + ", start=" + RealtyCommandSupport.fmtTime(auction.startDate())
                + ", bidDuration=" + DurationFormatter.format(Duration.ofSeconds(auction.biddingDurationSeconds()))
                + ", minBid=" + RealtyCommandSupport.fmt(auction.minBid())
                + ", minStep=" + RealtyCommandSupport.fmt(auction.minStep())
                + ", deadline=" + RealtyCommandSupport.fmtTime(auction.paymentDeadline())
                + ", highest=" + (highest == null ? "none" : RealtyCommandSupport.fmt(highest.bidAmount())
                + " by " + realty.partyNames().display(highest.bidder())));
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Agents
    // ---------------------------------------------------------------------------------------------

    private int agentInvite(CommandContext<CommandSourceStack> ctx, String regionArg, String playerArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID inviteeId = realty.partyNames().findPlayer(playerArg);
        if (inviteeId == null) {
            sup.fail(source, MessageKeys.COMMON_PLAYER_NOT_FOUND, Placeholder.unparsed("player", playerArg));
            return 0;
        }
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext inviter = realty.actors().forRegion(player.getUUID(), Permissions.isAdmin(source), ref);
                ActorContext invitee = realty.actors().forRegion(inviteeId, false, ref);
                RealtyBackend.InviteAgentResult result = backend.inviteAgent(ref.id(), ref.worldId(), inviter,
                        invitee, Permissions.isAdmin(source));
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.InviteAgentResult.Success ignored -> {
                            sup.info(source, MessageKeys.AGENT_INVITE_SUCCESS,
                                    Placeholder.unparsed("player", realty.partyNames().playerName(inviteeId)),
                                    Placeholder.unparsed("region", ref.id()));
                            realty.notifications().notifyParty(Party.personal(inviteeId), ref,
                                    MessageKeys.NOTIFICATION_AGENT_INVITED,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("player", realty.partyNames().display(Party.personal(player.getUUID()))));
                        }
                        case RealtyBackend.InviteAgentResult.NoFreeholdContract ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_NO_FREEHOLD, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.InviteAgentResult.NotTitleHolder ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_NOT_TITLEHOLDER, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.InviteAgentResult.IsTitleHolder ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_IS_TITLEHOLDER);
                        case RealtyBackend.InviteAgentResult.IsAuthority ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_IS_AUTHORITY,
                                        Placeholder.unparsed("player", realty.partyNames().playerName(inviteeId)));
                        case RealtyBackend.InviteAgentResult.AlreadyAgent ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_ALREADY_AGENT,
                                        Placeholder.unparsed("player", realty.partyNames().playerName(inviteeId)),
                                        Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.InviteAgentResult.AlreadyInvited ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_ALREADY_INVITED,
                                        Placeholder.unparsed("player", realty.partyNames().playerName(inviteeId)),
                                        Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.AGENT_INVITE_ERROR, failure));
            }
        });
        return 1;
    }

    private int agentAccept(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID playerId = player.getUUID();
        realty.executors().dbExec().execute(() -> {
            try {
                ActorContext invitee = realty.actors().forRegion(playerId, Permissions.isAdmin(source), ref);
                RealtyBackend.AcceptAgentInviteResult result = backend.acceptAgentInvite(ref.id(), ref.worldId(),
                        invitee, Permissions.isAdmin(source));
                realty.mainThread().execute(() -> {
                    switch (result) {
                        case RealtyBackend.AcceptAgentInviteResult.Success success -> {
                            if (ref.bounds() != null) {
                                RegionOps.addMember(ref.level(), ref.id(), playerId);
                            }
                            sup.info(source, MessageKeys.AGENT_INVITE_ACCEPT_SUCCESS,
                                    Placeholder.unparsed("region", ref.id()),
                                    Placeholder.unparsed("player", realty.partyNames().playerName(success.inviterId())));
                        }
                        case RealtyBackend.AcceptAgentInviteResult.NotFound ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_ACCEPT_NOT_FOUND, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.AcceptAgentInviteResult.AlreadyAgent ignored ->
                                sup.info(source, MessageKeys.AGENT_INVITE_ACCEPT_ALREADY_AGENT, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.AcceptAgentInviteResult.IsAuthority ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_ACCEPT_IS_AUTHORITY, Placeholder.unparsed("region", ref.id()));
                        case RealtyBackend.AcceptAgentInviteResult.IsTitleHolder ignored ->
                                sup.fail(source, MessageKeys.AGENT_INVITE_ACCEPT_IS_TITLEHOLDER, Placeholder.unparsed("region", ref.id()));
                    }
                });
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> sup.failError(source, MessageKeys.AGENT_INVITE_ACCEPT_ERROR, failure));
            }
        });
        return 1;
    }

    private int agentReject(CommandContext<CommandSourceStack> ctx, @Nullable String regionArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        RealtyBackend.RejectAgentInviteResult result = backend.rejectAgentInvite(ref.id(), ref.worldId(), player.getUUID());
        switch (result) {
            case RealtyBackend.RejectAgentInviteResult.Success success ->
                    sup.info(source, MessageKeys.AGENT_INVITE_REJECT_SUCCESS,
                            Placeholder.unparsed("region", ref.id()),
                            Placeholder.unparsed("player", realty.partyNames().playerName(success.inviterId())));
            case RealtyBackend.RejectAgentInviteResult.NotFound ignored ->
                    sup.fail(source, MessageKeys.AGENT_INVITE_REJECT_NOT_FOUND, Placeholder.unparsed("region", ref.id()));
        }
        return 1;
    }

    private int agentWithdraw(CommandContext<CommandSourceStack> ctx, String regionArg, String playerArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID inviteeId = realty.partyNames().findPlayer(playerArg);
        if (inviteeId == null) {
            sup.fail(source, MessageKeys.COMMON_PLAYER_NOT_FOUND, Placeholder.unparsed("player", playerArg));
            return 0;
        }
        RealtyBackend.WithdrawAgentInviteResult result = backend.withdrawAgentInvite(ref.id(), ref.worldId(), inviteeId);
        switch (result) {
            case RealtyBackend.WithdrawAgentInviteResult.Success ignored ->
                    sup.info(source, MessageKeys.AGENT_INVITE_WITHDRAW_SUCCESS,
                            Placeholder.unparsed("player", realty.partyNames().playerName(inviteeId)),
                            Placeholder.unparsed("region", ref.id()));
            case RealtyBackend.WithdrawAgentInviteResult.NotFound ignored ->
                    sup.fail(source, MessageKeys.AGENT_INVITE_WITHDRAW_NOT_FOUND,
                            Placeholder.unparsed("player", realty.partyNames().playerName(inviteeId)),
                            Placeholder.unparsed("region", ref.id()));
        }
        return 1;
    }

    private int agentRemove(CommandContext<CommandSourceStack> ctx, String regionArg, String playerArg) {
        CommandSourceStack source = ctx.getSource();
        RealtyBackend backend = sup.backend(source);
        if (backend == null) {
            return 0;
        }
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, false);
        if (ref == null) {
            return 0;
        }
        UUID auctioneerId = realty.partyNames().findPlayer(playerArg);
        if (auctioneerId == null) {
            sup.fail(source, MessageKeys.COMMON_PLAYER_NOT_FOUND, Placeholder.unparsed("player", playerArg));
            return 0;
        }
        int removed = backend.removeSanctionedAuctioneer(ref.id(), ref.worldId(), auctioneerId, player.getUUID());
        if (removed > 0) {
            if (ref.bounds() != null) {
                RegionOps.removeMember(ref.level(), ref.id(), auctioneerId);
            }
            sup.info(source, MessageKeys.AGENT_REMOVE_SUCCESS,
                    Placeholder.unparsed("player", realty.partyNames().playerName(auctioneerId)),
                    Placeholder.unparsed("region", ref.id()));
        } else {
            sup.fail(source, MessageKeys.AGENT_REMOVE_NOT_FOUND,
                    Placeholder.unparsed("player", realty.partyNames().playerName(auctioneerId)),
                    Placeholder.unparsed("region", ref.id()));
        }
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Teleport
    // ---------------------------------------------------------------------------------------------

    private int teleport(CommandContext<CommandSourceStack> ctx, String regionArg) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = sup.player(source);
        if (player == null) {
            return 0;
        }
        RegionOps.RegionRef ref = sup.resolveRegion(source, regionArg, true);
        if (ref == null) {
            return 0;
        }
        WorldGuardBridge.RegionBounds b = ref.bounds();
        int startY = Math.min(b.maxY(), Math.max(b.minY(), realty.config().settings().teleportStartHeight()));
        int centerX = (b.minX() + b.maxX()) / 2;
        int centerZ = (b.minZ() + b.maxZ()) / 2;
        for (int y = startY; y >= b.minY(); y--) {
            BlockPos pos = new BlockPos(centerX, y, centerZ);
            if (!ref.level().isLoaded(pos)) {
                continue;
            }
            BlockState below = ref.level().getBlockState(pos.below());
            BlockState at = ref.level().getBlockState(pos);
            BlockState above = ref.level().getBlockState(pos.above());
            if (!below.isAir() && at.isAir() && above.isAir()) {
                player.teleportTo(ref.level(), centerX + 0.5, y, centerZ + 0.5, player.getYRot(), player.getXRot());
                sup.info(source, MessageKeys.TP_SUCCESS, Placeholder.unparsed("region", ref.id()));
                return 1;
            }
        }
        BlockPos fallback = new BlockPos(centerX, Math.max(b.minY(), Math.min(startY, b.maxY())), centerZ);
        player.teleportTo(ref.level(), centerX + 0.5, fallback.getY(), centerZ + 0.5, player.getYRot(), player.getXRot());
        sup.info(source, MessageKeys.TP_NO_SAFE_LOCATION, Placeholder.unparsed("region", ref.id()));
        return 1;
    }

    // ---------------------------------------------------------------------------------------------
    // Shared ownership helpers
    // ---------------------------------------------------------------------------------------------

    private MessageContainer messages() {
        return realty.messages();
    }

    /** Applies a titleholder's people/groups as the region's WorldGuard owners and clears members. */
    void applyTitleOwners(ServerLevel level, String regionId, @Nullable Party titleHolder) {
        if (!RegionOps.worldGuardAvailable() || WorldGuardBridge.regionOrNull(level, regionId) == null) {
            return;
        }
        try {
            if (titleHolder == null) {
                WorldGuardBridge.setOwners(level, regionId, Set.of(), Set.of());
                WorldGuardBridge.setMembers(level, regionId, Set.of(), Set.of());
                return;
            }
            switch (titleHolder) {
                case Party.Personal personal -> {
                    WorldGuardBridge.setOwners(level, regionId, Set.of(personal.playerUuid()), Set.of());
                    WorldGuardBridge.setMembers(level, regionId, Set.of(), Set.of());
                }
                case Party.Group group -> {
                    WorldGuardBridge.setOwners(level, regionId, Set.of(), Set.of(group.groupName()));
                    WorldGuardBridge.setMembers(level, regionId, Set.of(), Set.of());
                }
                case Party.Account account -> {
                    TreasuryApi treasury = realty.treasury();
                    Set<UUID> players = new java.util.HashSet<>();
                    if (treasury != null) {
                        try {
                            var row = treasury.getAccountById(account.accountId());
                            if (row != null && !row.isArchived()) {
                                for (var member : treasury.getMembers(account.accountId())) {
                                    players.add(member.getMemberUuid());
                                }
                                for (var authorizer : treasury.getAuthorizers(account.accountId())) {
                                    players.add(authorizer.getMemberUuid());
                                }
                            }
                        } catch (RuntimeException failure) {
                            realty.logger().log(java.util.logging.Level.WARNING,
                                    "Could not read the people of account #" + account.accountId()
                                            + " for region '" + regionId + "'", failure);
                        }
                    }
                    WorldGuardBridge.setOwners(level, regionId, players, Set.of());
                    WorldGuardBridge.setMembers(level, regionId, Set.of(), Set.of());
                }
            }
        } catch (Throwable failure) {
            realty.logger().log(java.util.logging.Level.WARNING,
                    "Could not update WorldGuard owners for region '" + regionId + "'", failure);
        }
    }

    void updateChildLandlords(ServerLevel level, String parentId, RealtyBackend backend, Party newLandlord) {
        if (!RegionOps.worldGuardAvailable()) {
            return;
        }
        try {
            List<String> children = WorldGuardBridge.childRegionIds(level, parentId);
            if (!children.isEmpty()) {
                backend.updateSubregionLandlords(children, RegionOps.worldId(level), newLandlord);
            }
        } catch (Throwable failure) {
            realty.logger().log(java.util.logging.Level.WARNING,
                    "Could not update subregion landlords for '" + parentId + "'", failure);
        }
    }
}
