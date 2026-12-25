package io.github.md5sha256.realty.neoforge;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.api.ActorContext;
import io.github.md5sha256.realty.api.Party;
import io.github.md5sha256.realty.api.RealtyBackend;
import io.github.md5sha256.realty.localisation.MessageContainer;
import io.github.md5sha256.realty.localisation.MessageKeys;
import io.github.md5sha256.realty.party.PartyName;
import io.github.md5sha256.realty.party.PartyRefusal;
import io.github.md5sha256.realty.party.PartyResolver;
import io.github.md5sha256.realty.party.PartyType;
import io.github.md5sha256.realty.settings.DefaultParties;
import io.github.md5sha256.realty.settings.PartySetting;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared helpers for the NeoForge /realty command classes: argument tokenizing/flag parsing,
 * region and party resolution, message helpers and async execution.
 */
final class RealtyCommandSupport {

    private static final Pattern DURATION_PART = Pattern.compile("(\\d+)([smhdw])");
    private static final Set<String> DEFAULT_VALUE_FLAGS = Set.of("--as", "--confirm", "--floor", "--ceiling");

    final Realty realty;

    RealtyCommandSupport(@NotNull Realty realty) {
        this.realty = realty;
    }

    // --- Messages ---

    MessageContainer messages() {
        return realty.messages();
    }

    void info(CommandSourceStack source, String key, TagResolver... placeholders) {
        AdventureSupport.send(source, messages().messageFor(key, placeholders));
    }

    void fail(CommandSourceStack source, String key, TagResolver... placeholders) {
        source.sendFailure(AdventureSupport.toVanilla(messages().messageFor(key, placeholders)));
    }

    void info(CommandSourceStack source, Component component) {
        AdventureSupport.send(source, component);
    }

    void fail(CommandSourceStack source, Component component) {
        source.sendFailure(AdventureSupport.toVanilla(component));
    }

    void plainInfo(CommandSourceStack source, String text) {
        source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(text), false);
    }

    void plainFail(CommandSourceStack source, String text) {
        source.sendFailure(net.minecraft.network.chat.Component.literal(text));
    }

    void failError(CommandSourceStack source, String key, Throwable error) {
        fail(source, key, Placeholder.unparsed("error", String.valueOf(rootMessage(error))));
    }

    void sendRefusal(CommandSourceStack source, PartyRefusal refusal) {
        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(Placeholder.unparsed("name", refusal.name()));
        refusal.placeholders().forEach((key, value) -> resolvers.add(Placeholder.unparsed(key, value)));
        fail(source, refusal.messageKey(), resolvers.toArray(TagResolver[]::new));
    }

    static String rootMessage(Throwable error) {
        Throwable cause = error.getCause() != null ? error.getCause() : error;
        return cause.getMessage() != null ? cause.getMessage() : cause.toString();
    }

    static String s(CommandContext<CommandSourceStack> ctx, String name) {
        return StringArgumentType.getString(ctx, name);
    }

    static double d(CommandContext<CommandSourceStack> ctx, String name) {
        return com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, name);
    }

    static int i(CommandContext<CommandSourceStack> ctx, String name) {
        return com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, name);
    }

    static RequiredArgumentBuilder<CommandSourceStack, String> wordArg(String name) {
        return Commands.argument(name, StringArgumentType.word());
    }

    static RequiredArgumentBuilder<CommandSourceStack, String> greedyArg(String name) {
        return Commands.argument(name, StringArgumentType.greedyString());
    }

    // --- Options ---

    static final class Opts {
        final List<String> positional = new ArrayList<>();
        final Map<String, String> values = new LinkedHashMap<>();
        boolean now;
        boolean force;
        boolean authority;
        boolean all;
        boolean includeWorldGuard;

        @Nullable String region() {
            return positional.isEmpty() ? null : positional.get(0);
        }

        @Nullable String value(String flag) {
            return values.get(flag);
        }

        @Nullable Double doubleValue(String flag) {
            String raw = values.get(flag);
            if (raw == null) {
                return null;
            }
            try {
                return Double.parseDouble(raw);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }

        @Nullable Integer intValue(String flag) {
            String raw = values.get(flag);
            if (raw == null) {
                return null;
            }
            try {
                return Integer.parseInt(raw);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
    }

    static Opts opts(@Nullable String raw) {
        return opts(raw, DEFAULT_VALUE_FLAGS);
    }

    static Opts opts(@Nullable String raw, Set<String> valueFlags) {
        Opts opts = new Opts();
        List<String> tokens = tokenize(raw);
        for (int idx = 0; idx < tokens.size(); idx++) {
            String token = tokens.get(idx);
            if (valueFlags.contains(token) && idx + 1 < tokens.size()) {
                opts.values.put(token, tokens.get(++idx));
                continue;
            }
            switch (token) {
                case "--now" -> opts.now = true;
                case "--force" -> opts.force = true;
                case "--authority" -> opts.authority = true;
                case "--all" -> opts.all = true;
                case "--includeworldguard" -> opts.includeWorldGuard = true;
                default -> {
                    if (token.startsWith("--") && valueFlags.contains(token)) {
                        // missing value: ignore
                    } else {
                        opts.positional.add(token);
                    }
                }
            }
        }
        return opts;
    }

    static List<String> tokenize(@Nullable String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '"') {
                quoted = !quoted;
                current.append(c);
            } else if (Character.isWhitespace(c) && !quoted) {
                if (current.length() > 0) {
                    out.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            out.add(current.toString());
        }
        return out;
    }

    static long parseDurationSeconds(String raw) {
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

    // --- Resolution helpers ---

    @Nullable RealtyBackend backend(CommandSourceStack source) {
        if (!realty.ready()) {
            plainFail(source, "Realty's backend is not available. Check the server log and config/realty/config.yml, then run /realty reload.");
            return null;
        }
        return Realty.backend();
    }

    @Nullable ServerPlayer player(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            fail(source, MessageKeys.COMMON_PLAYERS_ONLY);
        }
        return player;
    }

    @Nullable RegionOps.RegionRef resolveRegion(CommandSourceStack source, @Nullable String regionId,
                                                boolean requireWorldGuard) {
        RealtyBackend backend = backend(source);
        if (backend == null) {
            return null;
        }
        ServerPlayer player = source.getPlayer();
        if (regionId == null) {
            if (player == null) {
                plainFail(source, "Specify a region id when running this command from the console.");
                return null;
            }
            if (!RegionOps.worldGuardAvailable()) {
                plainFail(source, "WorldGuard is not installed; cannot find the region at your location.");
                return null;
            }
            RegionOps.RegionRef atPlayer = RegionOps.regionAt(player);
            if (atPlayer == null) {
                fail(source, MessageKeys.ERROR_NO_REGION);
                return null;
            }
            return atPlayer;
        }
        ServerLevel preferred = player != null ? player.serverLevel() : source.getLevel();
        RegionOps.RegionRef ref = RegionOps.findRegion(source.getServer(), preferred, regionId, backend);
        if (ref == null) {
            plainFail(source, "Unknown region '" + regionId + "' (not in WorldGuard or Realty).");
            return null;
        }
        if (requireWorldGuard && ref.bounds() == null) {
            plainFail(source, "Region '" + regionId + "' is registered in Realty but does not exist in WorldGuard.");
            return null;
        }
        return ref;
    }

    @Nullable Party resolveParty(CommandSourceStack source, String raw, Set<PartyType> accepted) {
        PartyResolver resolver = realty.partyResolver();
        if (resolver == null) {
            fail(source, MessageKeys.COMMON_ERROR, Placeholder.unparsed("error", "Party resolution is not ready yet."));
            return null;
        }
        var parsed = PartyName.parse(raw);
        if (parsed instanceof PartyRefusal refusal) {
            sendRefusal(source, refusal);
            return null;
        }
        if (!(parsed instanceof PartyName name)) {
            plainFail(source, "Invalid party name '" + raw + "'.");
            return null;
        }
        ServerPlayer player = source.getPlayer();
        var resolution = resolver.resolve(name, accepted, player == null ? null : player.getUUID());
        if (resolution instanceof PartyResolver.Resolution.Resolved resolved) {
            return resolved.party();
        }
        if (resolution instanceof PartyRefusal refusal) {
            sendRefusal(source, refusal);
            return null;
        }
        plainFail(source, "Could not resolve party '" + raw + "'.");
        return null;
    }

    @Nullable Party resolveDefaultParty(CommandSourceStack source, String role, @Nullable PartySetting setting,
                                        String configuredFallback) {
        DefaultParties defaults = realty.defaultParties();
        Party fallback = switch (role) {
            case "authority" -> defaults.freeholdAuthority();
            case "landlord" -> defaults.leaseholdLandlord();
            case "titleholder" -> defaults.freeholdTitleholder();
            default -> null;
        };
        if (setting != null && fallback == null) {
            if ("titleholder".equals(role) && !defaults.freeholdTitleholderUnresolved()) {
                return null; // no default titleholder configured
            }
            fail(source, MessageKeys.ERROR_DEFAULT_PARTY_UNRESOLVED, Placeholder.unparsed("role", role));
            return null;
        }
        if (fallback != null) {
            return fallback;
        }
        if (configuredFallback != null && !configuredFallback.isBlank()) {
            return resolveParty(source, configuredFallback, PartyType.ALL);
        }
        fail(source, MessageKeys.ERROR_DEFAULT_PARTY_UNRESOLVED, Placeholder.unparsed("role", role));
        return null;
    }

    ActorContext actorFor(CommandSourceStack source, boolean bypass, RegionOps.RegionRef ref, Party... extra) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return ActorContext.console();
        }
        return realty.actors().forRegion(player.getUUID(), bypass, ref, extra);
    }

    void async(CommandSourceStack source, Runnable work, @Nullable Runnable onMain) {
        realty.executors().dbExec().execute(() -> {
            try {
                work.run();
                if (onMain != null) {
                    realty.mainThread().execute(onMain);
                }
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> failError(source, MessageKeys.COMMON_ERROR, failure));
            }
        });
    }

    <T> void async(CommandSourceStack source, Supplier<T> work, Consumer<T> onMain) {
        realty.executors().dbExec().execute(() -> {
            try {
                T result = work.get();
                realty.mainThread().execute(() -> onMain.accept(result));
            } catch (Throwable failure) {
                realty.mainThread().execute(() -> failError(source, MessageKeys.COMMON_ERROR, failure));
            }
        });
    }

    static String fmt(double amount) {
        return EconomyService.format(amount);
    }

    static String fmtTime(@Nullable java.time.LocalDateTime time) {
        return time == null ? "N/A" : io.github.md5sha256.realty.api.DateTimeFormatters.DATE_TIME.format(time);
    }

    static String fmtInstant(@Nullable java.time.Instant time) {
        return time == null ? "N/A" : io.github.md5sha256.realty.api.DateTimeFormatters.DATE_TIME.format(
                java.time.LocalDateTime.ofInstant(time, java.time.ZoneId.systemDefault()));
    }

    static String stateName(@Nullable io.github.md5sha256.realty.api.RegionState state) {
        return state == null ? "UNREGISTERED" : state.name();
    }

    static @Nullable UUID playerId(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        return player == null ? null : player.getUUID();
    }
}
