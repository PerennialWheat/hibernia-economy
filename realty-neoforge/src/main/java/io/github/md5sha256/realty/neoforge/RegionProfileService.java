package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.api.RegionState;
import io.github.md5sha256.realty.api.SignProfile;
import io.github.md5sha256.realty.settings.GroupedRegionProfile;
import io.github.md5sha256.realty.settings.RegionProfile;
import io.github.md5sha256.realty.settings.RegionProfileSettings;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages and resolves WorldGuard flag/priority profiles and sign profiles based on a region's
 * {@link RegionState}. Ported from Realty's RegionProfileService; WorldGuard flag parsing lives in
 * {@link WorldGuardBridge#applyFlags}.
 */
public final class RegionProfileService {

    private static final Pattern PLACEHOLDER = Pattern.compile("<([^<>]+)>");
    private static final String VALUE_TAG_PREFIX = "realty-value-";

    private final Logger logger;
    private final EnumMap<RegionState, FlagProfile> globalFlagProfiles = new EnumMap<>(RegionState.class);
    private final HashMap<String, EnumMap<RegionState, FlagProfile>> groupedFlagProfiles = new HashMap<>();
    private final EnumMap<RegionState, SignProfile> globalSignProfiles = new EnumMap<>(RegionState.class);
    private final HashMap<String, EnumMap<RegionState, SignProfile>> groupedSignProfiles = new HashMap<>();

    public RegionProfileService(@NotNull Logger logger) {
        this.logger = logger;
    }

    public void configure(@NotNull RegionProfileSettings settings) {
        clearGroupedFlagProfiles();
        clearGroupedSignProfiles();
        globalFlagProfiles.clear();
        globalSignProfiles.clear();
        Map<RegionState, RegionProfile> global = settings.global();
        if (global != null) {
            for (Map.Entry<RegionState, RegionProfile> entry : global.entrySet()) {
                setGlobalFlagProfile(entry.getKey(), entry.getValue().priority(), entry.getValue().flags());
                if (entry.getValue().sign() != null) {
                    setGlobalSignProfile(entry.getKey(), entry.getValue().sign());
                }
            }
        }
        List<GroupedRegionProfile> grouped = settings.grouped();
        if (grouped != null) {
            for (GroupedRegionProfile group : grouped) {
                Map<RegionState, FlagProfile> states = new HashMap<>();
                Map<RegionState, SignProfile> signs = new HashMap<>();
                for (Map.Entry<RegionState, RegionProfile> entry : group.states().entrySet()) {
                    states.put(entry.getKey(), new FlagProfile(entry.getValue().priority(), entry.getValue().flags()));
                    if (entry.getValue().sign() != null) {
                        signs.put(entry.getKey(), entry.getValue().sign());
                    }
                }
                addGroupedFlagProfile(group.regions(), states);
                if (!signs.isEmpty()) {
                    addGroupedSignProfile(group.regions(), signs);
                }
            }
        }
    }

    public void setGlobalFlagProfile(@NotNull RegionState state, @Nullable Integer priority,
                                     @NotNull Map<String, String> flags) {
        this.globalFlagProfiles.put(state, new FlagProfile(priority, new LinkedHashMap<>(flags)));
    }

    public void addGroupedFlagProfile(@NotNull Set<String> regionNames,
                                      @NotNull Map<RegionState, FlagProfile> states) {
        EnumMap<RegionState, FlagProfile> copied = new EnumMap<>(RegionState.class);
        for (Map.Entry<RegionState, FlagProfile> entry : states.entrySet()) {
            copied.put(entry.getKey(), new FlagProfile(entry.getValue().priority(),
                    new LinkedHashMap<>(entry.getValue().flags())));
        }
        for (String regionName : regionNames) {
            this.groupedFlagProfiles.merge(regionName, copied, (existing, incoming) -> {
                for (Map.Entry<RegionState, FlagProfile> entry : incoming.entrySet()) {
                    existing.merge(entry.getKey(), entry.getValue(), (oldProfile, newProfile) -> {
                        Map<String, String> merged = new LinkedHashMap<>(oldProfile.flags());
                        merged.putAll(newProfile.flags());
                        Integer priority = newProfile.priority() != null ? newProfile.priority() : oldProfile.priority();
                        return new FlagProfile(priority, merged);
                    });
                }
                return existing;
            });
        }
    }

    public boolean hasGroupedProfile(@NotNull String regionName) {
        return this.groupedFlagProfiles.containsKey(regionName) || this.groupedSignProfiles.containsKey(regionName);
    }

    public void clearGroupedFlagProfiles() {
        this.groupedFlagProfiles.clear();
    }

    public void setGlobalSignProfile(@NotNull RegionState state, @NotNull SignProfile profile) {
        this.globalSignProfiles.put(state, profile);
    }

    public void addGroupedSignProfile(@NotNull Set<String> regionNames, @NotNull Map<RegionState, SignProfile> states) {
        EnumMap<RegionState, SignProfile> copied = new EnumMap<>(RegionState.class);
        copied.putAll(states);
        for (String regionName : regionNames) {
            this.groupedSignProfiles.merge(regionName, copied, (existing, incoming) -> {
                existing.putAll(incoming);
                return existing;
            });
        }
    }

    public void clearGroupedSignProfiles() {
        this.groupedSignProfiles.clear();
    }

    public boolean hasAnyProfile() {
        return !globalFlagProfiles.isEmpty() || !groupedFlagProfiles.isEmpty()
                || !globalSignProfiles.isEmpty() || !groupedSignProfiles.isEmpty();
    }

    /** The merged flag profile (priority + flags with placeholders substituted) for a region and state. */
    public @NotNull ResolvedFlags resolveFlags(@NotNull String regionId, @NotNull RegionState state,
                                               @NotNull Map<String, String> placeholders) {
        Integer priority = null;
        Map<String, String> flags = new LinkedHashMap<>();
        priority = applyProfile(globalFlagProfiles.get(RegionState.ALL), placeholders, flags, priority);
        if (state != RegionState.ALL) {
            priority = applyProfile(globalFlagProfiles.get(state), placeholders, flags, priority);
        }
        EnumMap<RegionState, FlagProfile> grouped = groupedFlagProfiles.get(regionId);
        if (grouped != null) {
            priority = applyProfile(grouped.get(RegionState.ALL), placeholders, flags, priority);
            if (state != RegionState.ALL) {
                priority = applyProfile(grouped.get(state), placeholders, flags, priority);
            }
        }
        return new ResolvedFlags(priority, flags);
    }

    private @Nullable Integer applyProfile(@Nullable FlagProfile profile, @NotNull Map<String, String> placeholders,
                                           @NotNull Map<String, String> into, @Nullable Integer currentPriority) {
        if (profile == null) {
            return currentPriority;
        }
        for (Map.Entry<String, String> entry : profile.flags().entrySet()) {
            into.put(entry.getKey(), replacePlaceholders(entry.getValue(), placeholders));
        }
        return profile.priority() != null ? profile.priority() : currentPriority;
    }

    /** Whether the region has a flag profile configured for the given state (global or grouped). */
    public boolean hasFlagProfile(@NotNull String regionId, @NotNull RegionState state) {
        if (globalFlagProfiles.containsKey(state) || globalFlagProfiles.containsKey(RegionState.ALL)) {
            return true;
        }
        EnumMap<RegionState, FlagProfile> grouped = groupedFlagProfiles.get(regionId);
        return grouped != null && (grouped.containsKey(state) || grouped.containsKey(RegionState.ALL));
    }

    public @Nullable ResolvedSignProfile resolveSignProfile(@NotNull String regionId, @NotNull RegionState state,
                                                            @NotNull Map<String, String> placeholders) {
        SignProfile effective = null;
        SignProfile globalAll = this.globalSignProfiles.get(RegionState.ALL);
        if (globalAll != null) {
            effective = globalAll;
        }
        if (state != RegionState.ALL) {
            SignProfile globalState = this.globalSignProfiles.get(state);
            if (globalState != null) {
                effective = globalState;
            }
        }
        EnumMap<RegionState, SignProfile> grouped = this.groupedSignProfiles.get(regionId);
        if (grouped != null) {
            SignProfile groupedAll = grouped.get(RegionState.ALL);
            if (groupedAll != null) {
                effective = groupedAll;
            }
            if (state != RegionState.ALL) {
                SignProfile groupedState = grouped.get(state);
                if (groupedState != null) {
                    effective = groupedState;
                }
            }
        }
        if (effective == null) {
            return null;
        }
        MiniMessage miniMessage = MiniMessage.miniMessage();
        List<Component> resolvedLines = new ArrayList<>(effective.lines().size());
        for (String line : effective.lines()) {
            resolvedLines.add(resolveLine(miniMessage, line, placeholders));
        }
        return new ResolvedSignProfile(resolvedLines,
                resolveCommands(effective.rightClickCommands(), placeholders),
                resolveCommands(effective.leftClickCommands(), placeholders));
    }

    private @NotNull List<String> resolveCommands(@Nullable List<String> commands,
                                                  @NotNull Map<String, String> placeholders) {
        if (commands == null || commands.isEmpty()) {
            return List.of();
        }
        List<String> resolved = new ArrayList<>(commands.size());
        for (String command : commands) {
            resolved.add(replacePlaceholders(command, placeholders));
        }
        return resolved;
    }

    private static @NotNull Component resolveLine(@NotNull MiniMessage miniMessage, @NotNull String line,
                                                  @NotNull Map<String, String> placeholders) {
        if (placeholders.isEmpty() || line.indexOf('<') == -1) {
            return miniMessage.deserialize(line);
        }
        String prefix = VALUE_TAG_PREFIX;
        while (line.contains(prefix)) {
            prefix = "x" + prefix;
        }
        Map<String, String> tagNames = new HashMap<>();
        TagResolver.Builder resolver = TagResolver.builder();
        boolean[] inPlainArgument = plainTagArguments(line);
        Matcher matcher = PLACEHOLDER.matcher(line);
        StringBuilder rewritten = new StringBuilder(line.length());
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = placeholders.get(key);
            boolean escaped = matcher.start() > 0 && line.charAt(matcher.start() - 1) == '\\';
            if (value == null || escaped || inPlainArgument[matcher.start()]) {
                matcher.appendReplacement(rewritten, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            String tagName = tagNames.get(key);
            if (tagName == null) {
                tagName = prefix + tagNames.size();
                tagNames.put(key, tagName);
                resolver.resolver(Placeholder.unparsed(tagName, value));
            }
            matcher.appendReplacement(rewritten, Matcher.quoteReplacement("<" + tagName + ">"));
        }
        matcher.appendTail(rewritten);
        return miniMessage.deserialize(rewritten.toString(), resolver.build());
    }

    private static boolean[] plainTagArguments(@NotNull String line) {
        boolean[] plain = new boolean[line.length()];
        boolean inTag = false;
        boolean hover = false;
        char quote = 0;
        int tagStart = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                plain[i] = !hover;
                if (c == quote && line.charAt(i - 1) != '\\') {
                    quote = 0;
                }
            } else if (inTag) {
                if (c == '\'' || c == '"') {
                    quote = c;
                    String name = line.substring(tagStart, i);
                    hover = name.startsWith("hover:");
                } else if (c == '>') {
                    inTag = false;
                }
            } else if (c == '<' && (i == 0 || line.charAt(i - 1) != '\\')) {
                inTag = true;
                tagStart = i + 1;
            }
        }
        return plain;
    }

    private @NotNull String replacePlaceholders(@NotNull String value, @NotNull Map<String, String> placeholders) {
        if (placeholders.isEmpty() || value.indexOf('<') == -1) {
            return value;
        }
        Matcher matcher = PLACEHOLDER.matcher(value);
        StringBuilder result = new StringBuilder(value.length());
        while (matcher.find()) {
            String replacement = placeholders.get(matcher.group(1));
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement != null ? replacement : matcher.group()));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    public record FlagProfile(@Nullable Integer priority, @NotNull Map<String, String> flags) {
    }

    public record ResolvedFlags(@Nullable Integer priority, @NotNull Map<String, String> flags) {
    }

    public record ResolvedSignProfile(@NotNull List<Component> lines,
                                      @NotNull List<String> rightClickCommands,
                                      @NotNull List<String> leftClickCommands) {
    }
}
