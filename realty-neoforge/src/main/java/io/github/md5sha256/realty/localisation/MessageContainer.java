package io.github.md5sha256.realty.localisation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Realty's message store (messages.yml). Templates are MiniMessage strings; {@code <prefix>} is
 * always available, as are the placeholders given to {@link #messageFor}.
 */
public class MessageContainer {

    private static final String COMMAND_STAND_IN = "/realty-command-link";

    private final Map<String, String> templates = new LinkedHashMap<>();
    private volatile Component prefix = Component.empty();

    public MessageContainer() {
    }

    /** Loads (or reloads) every flattened key of the messages.yml node. */
    public synchronized void load(@NotNull ConfigurationNode root) {
        Map<String, String> loaded = new LinkedHashMap<>();
        collect(root, "", loaded);
        templates.clear();
        templates.putAll(loaded);
        String rawPrefix = templates.get("prefix");
        if (rawPrefix == null) {
            prefix = Component.empty();
        } else {
            try {
                prefix = MiniMessage.miniMessage().deserialize(rawPrefix);
            } catch (RuntimeException ex) {
                prefix = Component.text(rawPrefix);
            }
        }
    }

    private static void collect(@NotNull ConfigurationNode node, @NotNull String path,
                                @NotNull Map<String, String> into) {
        if (node.isList()) {
            java.util.List<String> lines = new ArrayList<>();
            for (ConfigurationNode child : node.childrenList()) {
                String value = child.getString();
                if (value != null) {
                    lines.add(value);
                }
            }
            if (!path.isEmpty() && !lines.isEmpty()) {
                into.put(path, String.join("<newline>", lines));
            }
            return;
        }
        Map<Object, ? extends ConfigurationNode> children = node.childrenMap();
        if (children.isEmpty()) {
            String value = node.getString();
            if (!path.isEmpty() && value != null) {
                into.put(path, value);
            }
            return;
        }
        for (Map.Entry<Object, ? extends ConfigurationNode> entry : children.entrySet()) {
            String key = String.valueOf(entry.getKey());
            String childPath = path.isEmpty() ? key : path + "." + key;
            collect(entry.getValue(), childPath, into);
        }
    }

    /** The raw template for {@code key}, or {@code key} itself when it is not configured. */
    public @NotNull String miniMessageFormattedFor(@NotNull String key) {
        String template = templates.get(key);
        return template != null ? template : key;
    }

    public boolean has(@NotNull String key) {
        return templates.containsKey(key);
    }

    private static final java.time.format.DateTimeFormatter TIME_FORMAT =
            java.time.format.DateTimeFormatter.ofPattern("HH:mm");

    private static TagResolver builtins(Component prefix) {
        return TagResolver.resolver(Placeholder.component("prefix", prefix),
                Placeholder.unparsed("time", java.time.LocalTime.now().format(TIME_FORMAT)));
    }

    /** Renders an already-substituted MiniMessage string, resolving {@code <prefix>} as usual. */
    public @NotNull Component deserializeRaw(@NotNull String raw) {
        return MiniMessage.miniMessage().deserialize(raw, builtins(prefix));
    }

    /** Renders the message {@code key} with {@code placeholders} and the configured prefix. */
    public @NotNull Component messageFor(@NotNull String key, @NotNull TagResolver... placeholders) {
        String template = templates.get(key);
        if (template == null) {
            return Component.text(key);
        }
        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(builtins(prefix));
        for (TagResolver placeholder : placeholders) {
            resolvers.add(placeholder);
        }
        return MiniMessage.miniMessage().deserialize(template, TagResolver.resolver(resolvers));
    }

    /**
     * Renders the message {@code key}, whose {@code <command>} placeholder then runs {@code command}
     * as a click action. The command is inserted as a plain payload after parsing so a name in it
     * cannot inject MiniMessage tags.
     */
    public @NotNull Component commandLink(@NotNull String key, @NotNull String command) {
        String raw = miniMessageFormattedFor(key).replace("<command>", COMMAND_STAND_IN);
        return withCommand(deserializeRaw(raw), command);
    }

    private static @NotNull Component withCommand(@NotNull Component component, @NotNull String command) {
        Component result = component;
        ClickEvent click = component.clickEvent();
        if (click != null && click.payload() instanceof ClickEvent.Payload.Text text
                && COMMAND_STAND_IN.equals(text.value())) {
            result = result.clickEvent(ClickEvent.clickEvent(click.action(), ClickEvent.Payload.string(command)));
        }
        List<Component> children = component.children();
        if (children.isEmpty()) {
            return result;
        }
        return result.children(children.stream().map(child -> withCommand(child, command)).toList());
    }
}
