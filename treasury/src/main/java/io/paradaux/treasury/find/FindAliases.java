package io.paradaux.treasury.find;

import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Typed /find aliases from config/treasury/find-aliases.yml. They map an alias to an item code. */
@Singleton
public final class FindAliases {

    private static final String DEFAULT_YAML = """
            # Optional typed /find aliases. Each alias resolves to an actual item code.
            # groupings:
            #   - item-code: DIAMOND
            #     aliases: [diamonds, diamond_gem]
            groupings: []
            """;
    private final Path file;
    private volatile Map<String, String> aliases = Map.of();

    public FindAliases() {
        this.file = FMLPaths.CONFIGDIR.get().resolve("treasury").resolve("find-aliases.yml");
        reload();
    }

    public synchronized void reload() {
        Map<String, String> next = new LinkedHashMap<>();
        try {
            boolean targetExists = Files.exists(file);
            Path source = targetExists ? file : legacySource();
            if (source == null) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, DEFAULT_YAML, StandardCharsets.UTF_8);
                source = file;
            }
            YamlConfig config = YamlConfig.load(source);
            Object raw = config.get("groupings");
            if (raw != null && !(raw instanceof List<?>)) {
                throw new IllegalArgumentException("groupings must be a list");
            }
            if (raw instanceof List<?> list) {
                for (Object entry : list) {
                    if (!(entry instanceof Map<?, ?> map)
                            || !(map.get("item-code") instanceof String code)
                            || code.isBlank()
                            || !(map.get("aliases") instanceof List<?> names)) {
                        throw new IllegalArgumentException("Each search grouping requires item-code and aliases");
                    }
                    for (Object name : names) {
                        if (!(name instanceof String alias) || alias.isBlank()) {
                            throw new IllegalArgumentException("Search aliases must be nonblank strings");
                        }
                        String key = alias.toLowerCase(Locale.ROOT);
                        String previous = next.putIfAbsent(key, code);
                        if (previous != null && !previous.equals(code)) {
                            throw new IllegalArgumentException("Conflicting search alias: " + alias);
                        }
                    }
                }
            }
            if (!targetExists) {
                // Import the legacy add-on groupings once, then keep the new file as the source of truth.
                if (source.equals(file)) {
                    Files.writeString(file, DEFAULT_YAML, StandardCharsets.UTF_8);
                } else {
                    Files.copy(source, file);
                }
            }
            aliases = Map.copyOf(next);
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException("Cannot load finder aliases; original files preserved", ex);
        }
    }

    private Path legacySource() {
        Path parent = file.getParent() == null ? null : file.getParent().getParent();
        if (parent != null) {
            Path modern = parent.resolve("ChestShopDatabase").resolve("item-code-groupings.yml");
            if (Files.exists(modern)) return modern;
        }
        try {
            Path plugins = FMLPaths.GAMEDIR.get().resolve("plugins")
                    .resolve("ChestShopDatabase").resolve("item-code-groupings.yml");
            if (Files.exists(plugins)) return plugins;
        } catch (RuntimeException ignored) {
            // no game dir yet
        }
        return null;
    }

    /** Resolve a typed alias to its item code, or return the input unchanged. */
    public String normalize(String typed) {
        if (typed == null) return "";
        String text = typed.trim();
        return aliases.getOrDefault(text.toLowerCase(Locale.ROOT), text);
    }

    /** Alias names currently configured (lower-case), for command suggestions. */
    public Set<String> names() {
        return aliases.keySet();
    }
}
