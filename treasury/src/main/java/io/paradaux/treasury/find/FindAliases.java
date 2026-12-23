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

/** Typed /find aliases from config/treasury/find-aliases.yml. They map an alias to an item code. */
@Singleton
public final class FindAliases {

    private static final String DEFAULT_YAML = """
            # Optional typed /find aliases. Each alias resolves to an actual registry item code.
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
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, DEFAULT_YAML, StandardCharsets.UTF_8);
            }
            YamlConfig config = YamlConfig.load(file);
            Object raw = config.get("groupings");
            if (raw instanceof List<?> list) {
                for (Object entry : list) {
                    if (!(entry instanceof Map<?, ?> map)) continue;
                    Object code = map.get("item-code");
                    Object aliasList = map.get("aliases");
                    if (code == null || !(aliasList instanceof List<?> names)) continue;
                    String itemCode = String.valueOf(code).trim();
                    if (itemCode.isEmpty()) continue;
                    for (Object name : names) {
                        if (name == null) continue;
                        String alias = String.valueOf(name).trim().toLowerCase(Locale.ROOT);
                        if (!alias.isEmpty()) next.putIfAbsent(alias, itemCode);
                    }
                }
            }
            aliases = Map.copyOf(next);
        } catch (IOException | RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(FindAliases.class)
                    .warn("Could not read {}; /find aliases disabled", file, ex);
            aliases = Map.of();
        }
    }

    /** Resolve a typed alias to its item code, or return the input unchanged. */
    public String normalize(String typed) {
        if (typed == null) return "";
        String text = typed.trim();
        return aliases.getOrDefault(text.toLowerCase(Locale.ROOT), text);
    }
}
