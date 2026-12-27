package io.paradaux.treasury.find;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.tac5studios.elementsvault.EconomyAPI;
import com.tac5studios.elementsvault.EconomyService;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import io.paradaux.hibernia.framework.platform.MinecraftText;
import io.paradaux.treasury.services.AccountService;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads {@code config/treasury/find.yml}: the /find result templates, click commands and
 * preview defaults. The keys and placeholders match the old ChestShop finder settings.
 */
@Singleton
public final class FindPresentation {

    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final List<String> PLACEHOLDERS = List.of(
            "owner", "quantity", "stock", "capacity", "buy-price", "sell-price",
            "buy-price-unit", "sell-price-unit", "account-balance", "affordable-batches",
            "affordable-items", "distance", "world", "x", "y", "z", "region-name");
    private static final Pattern TOKEN = Pattern.compile("%([a-z-]+)%");
    private static final String DEFAULT_YAML = """
            # /find presentation settings. Placeholders: %owner%, %quantity%, %stock%, %capacity%,
            # %buy-price%, %sell-price%, %buy-price-unit%, %sell-price-unit%, %account-balance%,
            # %affordable-batches%, %affordable-items%, %distance%, %world%, %x%, %y%, %z%, %region-name%.
            shop-icon-left-click-command: "compass transit <x> <y> <z>"
            shop-icon-right-click-command: "compass <x> <y> <z>"
            # Size of the floating item preview (0 < scale <= 4, default 0.5).
            shop-preview-scale: 0.5
            # Whether players see floating shop previews until they turn them off.
            shop-preview-default-visibility: true
            shop-template-buy:
              material: CHEST
              display-name: "<aqua>%owner%</aqua>"
              lore:
                - "Buy: %buy-price% (%buy-price-unit%/ea) | Sell: %sell-price% (%sell-price-unit%/ea)"
                - "Quantity: %quantity% | Stock: %stock% | Remaining capacity: %capacity%"
                - "%world%: %x%, %y%, %z%"
            shop-template-sell:
              material: CHEST
              display-name: "<aqua>%owner%</aqua>"
              lore:
                - "Buy: %buy-price% (%buy-price-unit%/ea) | Sell: %sell-price% (%sell-price-unit%/ea)"
                - "Quantity: %quantity% | Stock: %stock% | Remaining capacity: %capacity%"
                - "%world%: %x%, %y%, %z%"
            shop-template-both:
              material: CHEST
              display-name: "<aqua>%owner%</aqua>"
              lore:
                - "Buy: %buy-price% (%buy-price-unit%/ea) | Sell: %sell-price% (%sell-price-unit%/ea)"
                - "Quantity: %quantity% | Stock: %stock% | Remaining capacity: %capacity%"
                - "%world%: %x%, %y%, %z%"
            """;

    private final AccountService accounts;
    private final Path file;
    private volatile YamlConfig config = YamlConfig.empty();

    @Inject
    public FindPresentation(AccountService accounts) {
        this.accounts = accounts;
        this.file = FMLPaths.CONFIGDIR.get().resolve("treasury").resolve("find.yml");
        reload();
    }

    public synchronized void reload() {
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Path legacy = legacySettings();
                if (legacy != null) {
                    importLegacy(legacy);
                } else {
                    Files.writeString(file, DEFAULT_YAML, StandardCharsets.UTF_8);
                }
            }
            config = YamlConfig.load(file);
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException("Cannot read finder settings; original file preserved", ex);
        }
        applyDisplayDefaults();
    }

    private Path legacySettings() {
        Path parent = file.getParent() == null ? null : file.getParent().getParent();
        if (parent != null) {
            Path modern = parent.resolve("ChestShopDatabase").resolve("settings.yml");
            if (Files.exists(modern)) return modern;
        }
        try {
            Path plugins = FMLPaths.GAMEDIR.get().resolve("plugins")
                    .resolve("ChestShopDatabase").resolve("settings.yml");
            if (Files.exists(plugins)) return plugins;
        } catch (RuntimeException ignored) {
            // no game dir yet
        }
        return null;
    }

    private void importLegacy(Path legacy) throws IOException {
        String text = Files.readString(legacy, StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder(text);
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
        appendIfAbsent(out, text, "shop-preview-scale", "0.5");
        appendIfAbsent(out, text, "shop-preview-default-visibility", "true");
        appendIfAbsent(out, text, "shop-icon-left-click-command", "\"compass transit <x> <y> <z>\"");
        appendIfAbsent(out, text, "shop-icon-right-click-command", "\"compass <x> <y> <z>\"");
        Files.writeString(file, out.toString(), StandardCharsets.UTF_8);
    }

    private static void appendIfAbsent(StringBuilder out, String text, String key, String value) {
        if (Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*:").matcher(text).find()) return;
        out.append(key).append(": ").append(value).append('\n');
    }

    /** Applies the finder's preview scale/default visibility to Elements' display renderer. */
    public void applyDisplayDefaults() {
        try {
            EconomyAPI.get().flatMap(EconomyService::shopSettings)
                    .ifPresent(settings -> settings.setDisplayDefaults(previewScale(), defaultVisible()));
        } catch (RuntimeException ignored) {
            // Elements API disabled; renderer keeps its own shops.toml values
        }
    }

    public float previewScale() {
        double scale = config.getDouble("shop-preview-scale", 0.5);
        return Double.isFinite(scale) && scale > 0 && scale <= 4 ? (float) scale : 0.5f;
    }

    public boolean defaultVisible() {
        return config.getBoolean("shop-preview-default-visibility", true);
    }

    public String command(FoundShop shop, boolean transit) {
        String template = config.getString(
                transit ? "shop-icon-left-click-command" : "shop-icon-right-click-command",
                transit ? "compass transit <x> <y> <z>" : "compass <x> <y> <z>");
        if (template == null) return "";
        return template.replace("<x>", Integer.toString(shop.x()))
                .replace("<y>", Integer.toString(shop.y()))
                .replace("<z>", Integer.toString(shop.z()));
    }

    /** Only replace the stock shortcuts when this server supplies no compass command. */
    boolean needsFallback(ServerPlayer player, FoundShop shop, boolean transit) {
        String command = command(shop, transit);
        return stockCompass(command, transit, shop.x(), shop.y(), shop.z())
                && player.server.getCommands().getDispatcher().getRoot().getChild("compass") == null;
    }

    static boolean stockCompass(String command, boolean transit, int x, int y, int z) {
        return command.equals((transit ? "compass transit " : "compass ") + x + " " + y + " " + z);
    }

    /** Runs a configured navigation command with the player's own permissions, never as console. */
    public void navigate(ServerPlayer player, FoundShop shop, boolean transit) {
        String world = io.paradaux.treasury.elements.ElementsIds.worldName(player.level().dimension());
        if (!world.equals(shop.world())) return;
        String command = command(shop, transit).strip();
        if (command.startsWith("/")) command = command.substring(1);
        if (!command.isEmpty() && command.indexOf('\n') < 0 && command.indexOf('\r') < 0) {
            player.server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), command);
        }
    }

    private static String prefix(FoundShop shop) {
        return shop.shopType().templateKey();
    }

    private static Item resolveMaterial(String name) {
        if (name == null || name.isBlank()) return null;
        String text = name.trim().toLowerCase(Locale.ROOT);
        ResourceLocation id = text.contains(":")
                ? ResourceLocation.tryParse(text)
                : ResourceLocation.tryParse("minecraft:" + text.replace(' ', '_'));
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return null;
        Item item = BuiltInRegistries.ITEM.get(id);
        return item == Items.AIR ? null : item;
    }

    /** The icon item for a result, or null when the configured material is invalid. */
    public Item iconItem(FoundShop shop) {
        return resolveMaterial(config.getString(prefix(shop) + ".material", "CHEST"));
    }

    public ItemStack icon(FoundShop shop) {
        Item item = iconItem(shop);
        return item == null ? null : new ItemStack(item);
    }

    public net.minecraft.network.chat.Component title(FoundShop shop) {
        String template = config.getString(prefix(shop) + ".display-name", "<aqua>%owner%</aqua>");
        return render(template == null ? "" : template, new Values(shop));
    }

    public List<net.minecraft.network.chat.Component> lore(FoundShop shop) {
        Values values = new Values(shop);
        List<net.minecraft.network.chat.Component> out = new ArrayList<>();
        for (String line : loreTemplates(shop)) out.add(render(line, values));
        return out;
    }

    private List<String> loreTemplates(FoundShop shop) {
        List<String> lines = new ArrayList<>(config.getStringList(prefix(shop) + ".lore"));
        if (lines.isEmpty()) {
            lines.addAll(List.of(
                    "Buy: %buy-price% (%buy-price-unit%/ea) | Sell: %sell-price% (%sell-price-unit%/ea)",
                    "Quantity: %quantity% | Stock: %stock% | Remaining capacity: %capacity%",
                    "%world%: %x%, %y%, %z%"));
        }
        if (shop.sellPrice() != null) {
            if (lines.stream().noneMatch(line -> line.contains("%account-balance%"))) {
                lines.add("Account balance: %account-balance%");
            }
            if (lines.stream().noneMatch(line -> line.contains("%affordable-batches%"))) {
                lines.add("Affordable batches: %affordable-batches% | Items: %affordable-items%");
            }
        }
        return lines;
    }

    private net.minecraft.network.chat.Component render(String template, Values values) {
        Matcher matcher = TOKEN.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            String replacement = PLACEHOLDERS.contains(key) ? values.escaped(key) : matcher.group();
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return MinecraftText.toMinecraft(MINI.deserialize(out.toString()));
    }

    private final class Values {
        private final FoundShop shop;
        private final Map<String, String> escaped = new HashMap<>();

        Values(FoundShop shop) {
            this.shop = shop;
        }

        String escaped(String key) {
            return escaped.computeIfAbsent(key, k -> MINI.escapeTags(raw(k)));
        }

        private String raw(String key) {
            return switch (key) {
                case "owner" -> shop.ownerName() == null ? "Admin Shop" : shop.ownerName();
                case "quantity" -> Integer.toString(shop.batchQty());
                case "stock" -> shop.stock() == null ? "∞" : shop.stock().toString();
                case "capacity" -> shop.capacity() == null ? "∞" : shop.capacity().toString();
                case "buy-price" -> formatPrice(shop.buyPrice());
                case "sell-price" -> formatPrice(shop.sellPrice());
                case "buy-price-unit" -> formatPrice(unit(shop.buyPrice()));
                case "sell-price-unit" -> formatPrice(unit(shop.sellPrice()));
                case "account-balance" -> shop.unlimitedFunds()
                        ? "Unlimited"
                        : shop.accountBalance() == null ? "Unknown" : formatPrice(shop.accountBalance());
                case "affordable-batches" -> {
                    BigInteger batches = shop.affordableBatches();
                    yield batches == null ? unbounded() : batches.toString();
                }
                case "affordable-items" -> {
                    BigInteger batches = shop.affordableBatches();
                    yield batches == null ? unbounded() : batches.multiply(BigInteger.valueOf(shop.batchQty())).toString();
                }
                case "distance" -> shop.distanceBlocks() < 0 ? "∞" : shop.distanceBlocks() + "m";
                case "world" -> shop.world() == null ? "" : shop.world();
                case "x" -> Integer.toString(shop.x());
                case "y" -> Integer.toString(shop.y());
                case "z" -> Integer.toString(shop.z());
                case "region-name" -> regionName(shop);
                default -> "";
            };
        }

        private String formatPrice(BigDecimal value) {
            if (value == null) return "—";
            return String.format(Locale.ROOT, "$%.2f", value);
        }

        private BigDecimal unit(BigDecimal value) {
            return value == null ? null : value.divide(BigDecimal.valueOf(Math.max(1, shop.batchQty())), 4, RoundingMode.HALF_UP);
        }

        private String unbounded() {
            return shop.unlimitedAffordableBatches() ? "Unlimited" : "Unknown";
        }

        private String regionName(FoundShop shop) {
            return io.paradaux.treasury.integration.WorldGuardHook.regionName(shop.world(), shop.x(), shop.y(), shop.z());
        }
    }

    /** Decodes a stored item preview from the item-data column, or falls back to the material. */
    public static ItemStack decodePreview(FoundShop shop, net.minecraft.server.MinecraftServer server) {
        return decodeItem(shop.itemData(), shop.material(), server);
    }

    /** Decodes a serialized ItemStack (SNBT) from {@code item_data}, or falls back to the material id. */
    public static ItemStack decodeItem(String itemData, String material, net.minecraft.server.MinecraftServer server) {
        if (itemData != null && !itemData.isBlank() && server != null) {
            try {
                net.minecraft.nbt.CompoundTag tag = net.minecraft.nbt.TagParser.parseTag(itemData);
                ItemStack parsed = ItemStack.parseOptional(server.registryAccess(), tag);
                if (!parsed.isEmpty()) return parsed;
            } catch (Exception ignored) {
                // fall back to the material icon
            }
        }
        Item item = null;
        if (material != null && !material.isBlank()) {
            String text = material.trim().toLowerCase(Locale.ROOT);
            ResourceLocation id = text.contains(":")
                    ? ResourceLocation.tryParse(text)
                    : ResourceLocation.tryParse("minecraft:" + text);
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)) item = BuiltInRegistries.ITEM.get(id);
        }
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }
}
