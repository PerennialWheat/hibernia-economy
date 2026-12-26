package io.paradaux.treasury.elements;

import io.paradaux.hibernia.framework.i18n.Message;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** Built-in English text for shop toggles and server-shop account routing when messages.properties lacks a key. */
public final class ShopMessages {

    /** Main ChestShop's message prefix. */
    public static final String SHOP_PREFIX = "<bold><#aabfff>SHOP</#aabfff></bold> <#b8b8b8>»</#b8b8b8>";

    private static final Map<String, String> DEFAULTS = Map.ofEntries(
            Map.entry("find.no-search", "{prefix}<#ff9999>Shop search is unavailable right now.</#ff9999>"),
            Map.entry("shop.sign-target", "{prefix}<#b8b8b8>Look at one of your shop signs (within 5 blocks).</#b8b8b8>"),
            Map.entry("shop.sign-no-access", "{prefix}<#ff9999>That isn't your shop.</#ff9999>"),
            Map.entry("shop.not-registered", "{prefix}<#ff9999>That shop couldn't be registered for /find, so the setting wasn't saved.</#ff9999>"),
            Map.entry("shop.visibility-set", "{prefix}<#b8b8b8>Shop is now</#b8b8b8> {secbegin}{value}{secend} <#b8b8b8>in /find.</#b8b8b8>"),
            Map.entry("shop.hologram-set", "{prefix}<#b8b8b8>Shop hologram is now</#b8b8b8> {secbegin}{value}{secend}<#b8b8b8>.</#b8b8b8>"),
            Map.entry("shop.preview-set", "{prefix}<#b8b8b8>Shop holograms are now</#b8b8b8> {secbegin}{value}{secend} <#b8b8b8>for you.</#b8b8b8>"),
            Map.entry("shop.settings-unavailable", "{prefix}<#ff9999>Shop settings are unavailable right now.</#ff9999>"),
            Map.entry("shop.server-account.failed", "{prefix}<#ff9999>Could not confirm the shop account change. Try again.</#ff9999>"),
            Map.entry("shop.server-account.set", "{prefix}<#b8b8b8>Server shop</#b8b8b8> {secbegin}{shop}{secend} <#b8b8b8>now routes through</#b8b8b8> {secbegin}{account}{secend}<#b8b8b8>.</#b8b8b8>"),
            Map.entry("shop.server-account.cleared", "{prefix}<#b8b8b8>Server shop</#b8b8b8> {secbegin}{shop}{secend} <#b8b8b8>now uses the default server account.</#b8b8b8>"),
            Map.entry("shop.server-account.unknown-shop", "{prefix}<#ff9999>Unknown server shop:</#ff9999> {secbegin}{shop}{secend}"),
            Map.entry("shop.server-account.not-found", "{prefix}<#ff9999>Government account not found:</#ff9999> {secbegin}{account}{secend}"),
            Map.entry("shop.server-account.not-government", "{prefix}<#ff9999>Only government accounts can back a server shop:</#ff9999> {secbegin}{account}{secend}"),
            Map.entry("shop.server-account.blocked", "{prefix}<#ff9999>That government account cannot back a shop:</#ff9999> {secbegin}{account}{secend}"),
            Map.entry("shop.server-account.no-access", "{prefix}<#ff9999>You do not have permission to run shops for that government account.</#ff9999>")
    );

    private ShopMessages() {}

    public static String fallback(String key) {
        return DEFAULTS.getOrDefault(key, key);
    }

    /** A plain ChestShop denial line with the SHOP brand prefix. */
    public static net.minecraft.network.chat.Component denial(String text) {
        return io.paradaux.hibernia.framework.platform.MinecraftText.toMinecraft(
                net.kyori.adventure.text.minimessage.MiniMessage.miniMessage()
                        .deserialize(SHOP_PREFIX + text));
    }

    /**
     * Ensure {@code {prefix}} in a shop/find message resolves to the SHOP brand. Shipped
     * messages.properties define {@code find.placeholder.prefix}/{@code shop.placeholder.prefix};
     * older config files that predate those keys fall back to the built-in SHOP prefix here.
     */
    public static Object[] withPrefix(Message message, String key, Object... pairs) {
        int dot = key.indexOf('.');
        String namespace = dot > 0 ? key.substring(0, dot) : "";
        if (!namespace.isEmpty() && message.has(Locale.ROOT, namespace + ".placeholder.prefix")) {
            return pairs;
        }
        Object[] out = Arrays.copyOf(pairs, pairs.length + 2);
        out[pairs.length] = "prefix";
        out[pairs.length + 1] = Message.rich(SHOP_PREFIX);
        return out;
    }
}
