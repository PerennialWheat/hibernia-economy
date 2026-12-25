package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.api.FeeQuote;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.localisation.MessageKeys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * The fees a sale would carry now, with the buyer's plot count that a levy's rate depends on.
 * Port of Realty's {@code command.util.FeePreview} for the NeoForge command layer.
 *
 * @param quote          the fees at the sale price
 * @param buyerPlots     how many titles the buyer holds
 * @param agentFeesIfRun the approved agent fees that apply only if their agent runs the sale
 */
public record FeePreview(@NotNull FeeQuote quote, int buyerPlots,
                         @NotNull List<RealtyBackend.FeeListing> agentFeesIfRun) {

    private static final String ROLE_AGENT = "agent";

    public FeePreview {
        agentFeesIfRun = List.copyOf(agentFeesIfRun);
    }

    public FeePreview(@NotNull FeeQuote quote, int buyerPlots) {
        this(quote, buyerPlots, List.of());
    }

    /** Looks up the quote and the plot count together; call on the database executor. */
    public static @NotNull FeePreview of(@NotNull RealtyBackend backend, @NotNull RegionOps.RegionRef region,
                                         @NotNull Party buyer, double price) {
        FeeQuote quote = backend.previewFees(region.id(), region.worldId(), buyer, price);
        int buyerPlots = backend.listOwnedRegions(buyer, 1, 0).totalCount();
        return new FeePreview(quote, buyerPlots);
    }

    /** As {@link #of}, for an offer, adding each approved agent fee as one that applies if that agent accepts. */
    public static @NotNull FeePreview ofOffer(@NotNull RealtyBackend backend, @NotNull RegionOps.RegionRef region,
                                              @NotNull Party buyer, double price) {
        FeePreview preview = of(backend, region, buyer, price);
        List<RealtyBackend.FeeListing> agentFees;
        try {
            agentFees = approvedAgentFees(backend.listFees(region.id(), region.worldId()));
        } catch (RuntimeException failure) {
            agentFees = List.of();
        }
        return new FeePreview(preview.quote(), preview.buyerPlots(), agentFees);
    }

    static @NotNull List<RealtyBackend.FeeListing> approvedAgentFees(@NotNull List<RealtyBackend.FeeListing> fees) {
        return fees.stream()
                .filter(fee -> ROLE_AGENT.equals(fee.role()) && fee.approved() && fee.recipient() != null)
                .toList();
    }

    public boolean hasFees() {
        return !quote.lines().isEmpty();
    }

    /**
     * {@code message}, followed by {@code headerKey}, the breakdown and any agent fees that apply
     * only if their agent runs the sale; {@code message} alone when there are none of either.
     */
    public @NotNull Component appendTo(@NotNull Component message, @NotNull String headerKey,
                                       @NotNull MessageContainer messages,
                                       @NotNull Function<Party, String> names) {
        if (!hasFees() && agentFeesIfRun.isEmpty()) {
            return message;
        }
        Component result = message.appendNewline().append(messages.messageFor(headerKey));
        if (hasFees()) {
            result = result.appendNewline()
                    .append(FeeQuoteFormatter.breakdown(quote, buyerPlots, messages, names));
        }
        for (RealtyBackend.FeeListing agentFee : agentFeesIfRun) {
            result = result.appendNewline().append(messages.messageFor(MessageKeys.FEES_BREAKDOWN_AGENT_IF_ACCEPTS,
                    Placeholder.unparsed("agent", names.apply(agentFee.recipient())),
                    Placeholder.unparsed("side", agentFee.side().name().toLowerCase(Locale.ROOT)),
                    Placeholder.unparsed("percent", agentFee.rate())));
        }
        return result;
    }
}
