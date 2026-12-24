package io.paradaux.treasury.find;

import com.google.inject.Singleton;
import com.tac5studios.elementsvault.EconomyAPI;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Readable {@code /find} names for plain potions (all four forms) and single-enchant enchanted
 * books, matching the ChestShop finder's shorthand names:
 * <ul>
 *   <li>potions: {@code Pot}/{@code Spl}/{@code Lin}/{@code Arr}, the effect, then {@code Ext} or
 *       {@code II} for the extended/strong variant ({@code Spl Healing II});</li>
 *   <li>books: {@code Bk}, the enchantment, then its level as a roman numeral when the enchantment
 *       has more than one level ({@code Bk Sharpness V}, {@code Bk Mending}).</li>
 * </ul>
 * An item only has a shorthand when it equals the plain item the shorthand decodes to, so renamed
 * potions, multi-enchant or over-levelled books keep their exact stored item key.
 */
@Singleton
public final class ShorthandItemCodec {

    private static final String BOOK_PREFIX = "Bk";
    private static final String EXTENDED = "Ext";
    private static final String STRONG = "II";
    private static final String LONG_KEY_PREFIX = "long_";
    private static final String STRONG_KEY_PREFIX = "strong_";
    private static final String[] NUMERALS = {"I", "II", "III", "IV", "V"};

    private static final Map<Item, String> POTION_FORMS = Map.of(
            Items.POTION, "Pot",
            Items.SPLASH_POTION, "Spl",
            Items.LINGERING_POTION, "Lin",
            Items.TIPPED_ARROW, "Arr");

    private static final Map<String, String> POTION_NAMES = Map.ofEntries(
            Map.entry("water", "Water"),
            Map.entry("mundane", "Mundane"),
            Map.entry("thick", "Thick"),
            Map.entry("awkward", "Awkward"),
            Map.entry("night_vision", "NightVis"),
            Map.entry("invisibility", "Invis"),
            Map.entry("leaping", "Leaping"),
            Map.entry("fire_resistance", "FireRes"),
            Map.entry("swiftness", "Swiftness"),
            Map.entry("slowness", "Slowness"),
            Map.entry("turtle_master", "Turtle"),
            Map.entry("water_breathing", "WaterBr"),
            Map.entry("healing", "Healing"),
            Map.entry("harming", "Harming"),
            Map.entry("poison", "Poison"),
            Map.entry("regeneration", "Regen"),
            Map.entry("strength", "Strength"),
            Map.entry("weakness", "Weakness"),
            Map.entry("luck", "Luck"),
            Map.entry("slow_falling", "SlowFall"),
            Map.entry("wind_charged", "WindChg"),
            Map.entry("weaving", "Weaving"),
            Map.entry("oozing", "Oozing"),
            Map.entry("infested", "Infested"));

    private static final Map<String, String> ENCHANTMENT_NAMES = Map.ofEntries(
            Map.entry("aqua_affinity", "AquaAffinity"),
            Map.entry("bane_of_arthropods", "Bane"),
            Map.entry("binding_curse", "Binding"),
            Map.entry("blast_protection", "BlastProt"),
            Map.entry("breach", "Breach"),
            Map.entry("channeling", "Channeling"),
            Map.entry("density", "Density"),
            Map.entry("depth_strider", "DepthStr"),
            Map.entry("efficiency", "Efficiency"),
            Map.entry("feather_falling", "FeatherFall"),
            Map.entry("fire_aspect", "FireAspect"),
            Map.entry("fire_protection", "FireProt"),
            Map.entry("flame", "Flame"),
            Map.entry("fortune", "Fortune"),
            Map.entry("frost_walker", "FrostWalker"),
            Map.entry("impaling", "Impaling"),
            Map.entry("infinity", "Infinity"),
            Map.entry("knockback", "Knockback"),
            Map.entry("looting", "Looting"),
            Map.entry("loyalty", "Loyalty"),
            Map.entry("luck_of_the_sea", "LuckOfSea"),
            Map.entry("lunge", "Lunge"),
            Map.entry("lure", "Lure"),
            Map.entry("mending", "Mending"),
            Map.entry("multishot", "Multishot"),
            Map.entry("piercing", "Piercing"),
            Map.entry("power", "Power"),
            Map.entry("projectile_protection", "ProjProt"),
            Map.entry("protection", "Protection"),
            Map.entry("punch", "Punch"),
            Map.entry("quick_charge", "QuickChg"),
            Map.entry("respiration", "Respiration"),
            Map.entry("riptide", "Riptide"),
            Map.entry("sharpness", "Sharpness"),
            Map.entry("silk_touch", "SilkTouch"),
            Map.entry("smite", "Smite"),
            Map.entry("soul_speed", "SoulSpeed"),
            Map.entry("sweeping_edge", "Sweeping"),
            Map.entry("swift_sneak", "SwiftSneak"),
            Map.entry("thorns", "Thorns"),
            Map.entry("unbreaking", "Unbreaking"),
            Map.entry("vanishing_curse", "Vanishing"),
            Map.entry("wind_burst", "WindBurst"));

    /** Lower-cased shorthand to the plain item it stands for. */
    private final Map<String, ItemStack> plainItems = new HashMap<>();
    private volatile boolean enchantmentsLoaded;

    public ShorthandItemCodec() {
        for (Map.Entry<Item, String> form : POTION_FORMS.entrySet()) {
            for (Map.Entry<ResourceKey<Potion>, Potion> entry : BuiltInRegistries.POTION.entrySet()) {
                ResourceLocation key = entry.getKey().location();
                if (!"minecraft".equals(key.getNamespace())) continue;
                String name = potionName(form.getValue(), key.getPath());
                if (name == null) continue;
                Holder<Potion> holder = BuiltInRegistries.POTION
                        .getHolder(entry.getKey())
                        .map(h -> (Holder<Potion>) h)
                        .orElse(null);
                if (holder == null) continue;
                ItemStack plain = PotionContents.createItemStack(form.getKey(), holder);
                plainItems.putIfAbsent(name.toLowerCase(Locale.ROOT), plain);
            }
        }
    }

    private void ensureEnchantments() {
        if (enchantmentsLoaded) return;
        synchronized (this) {
            if (enchantmentsLoaded) return;
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            Registry<Enchantment> registry;
            try {
                registry = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
            } catch (RuntimeException ex) {
                return;
            }
            for (Holder.Reference<Enchantment> holder : registry.holders().toList()) {
                ResourceLocation key = holder.key().location();
                if (!"minecraft".equals(key.getNamespace())) continue;
                String name = ENCHANTMENT_NAMES.get(key.getPath());
                if (name == null) continue;
                int maxLevel = holder.value().getMaxLevel();
                for (int level = 1; level <= maxLevel && level <= NUMERALS.length; level++) {
                    String shorthand = maxLevel == 1
                            ? BOOK_PREFIX + " " + name
                            : BOOK_PREFIX + " " + name + " " + NUMERALS[level - 1];
                    ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
                    ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                    mutable.set(holder, level);
                    book.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
                    plainItems.putIfAbsent(shorthand.toLowerCase(Locale.ROOT), book);
                }
            }
            enchantmentsLoaded = true;
        }
    }

    /** The shorthand for {@code item}, or {@code null} if it is not a plain potion or single-enchant book. */
    public String encode(ItemStack item) {
        if (item == null || item.isEmpty()) return null;
        ItemStack one = item.copyWithCount(1);
        String name = nameOf(one);
        if (name == null) return null;
        if (one.is(Items.ENCHANTED_BOOK)) ensureEnchantments();
        ItemStack plain = plainItems.get(name.toLowerCase(Locale.ROOT));
        if (plain == null) return null;
        boolean same = EconomyAPI.get()
                .map(economy -> economy.sameItem(one, plain))
                .orElseGet(() -> ItemStack.isSameItemSameComponents(one, plain));
        return same ? name : null;
    }

    /** Whether items of {@code item} can have a shorthand at all (potions, tipped arrows, books). */
    public static boolean names(Item item) {
        return item == Items.ENCHANTED_BOOK || POTION_FORMS.containsKey(item);
    }

    /** The plain item a shorthand stands for (matched case-insensitively), or {@code null}. */
    public ItemStack decode(String name) {
        if (name == null) return null;
        String text = name.trim();
        if (text.isEmpty()) return null;
        if (text.regionMatches(true, 0, BOOK_PREFIX + " ", 0, BOOK_PREFIX.length() + 1)) {
            ensureEnchantments();
        }
        ItemStack plain = plainItems.get(text.toLowerCase(Locale.ROOT));
        return plain == null ? null : plain.copy();
    }

    private static String nameOf(ItemStack item) {
        String form = POTION_FORMS.get(item.getItem());
        if (form != null) {
            PotionContents contents = item.get(DataComponents.POTION_CONTENTS);
            if (contents == null) return null;
            Holder<Potion> potion = contents.potion().orElse(null);
            if (potion == null) return null;
            ResourceLocation key = potion.unwrapKey().map(ResourceKey::location).orElse(null);
            if (key == null || !"minecraft".equals(key.getNamespace())) return null;
            return potionName(form, key.getPath());
        }
        if (item.is(Items.ENCHANTED_BOOK)) {
            ItemEnchantments stored = item.get(DataComponents.STORED_ENCHANTMENTS);
            if (stored == null || stored.size() != 1) return null;
            var entry = stored.entrySet().iterator().next();
            Holder<Enchantment> holder = entry.getKey();
            int level = entry.getIntValue();
            ResourceLocation key = holder.unwrapKey().map(ResourceKey::location).orElse(null);
            if (key == null || !"minecraft".equals(key.getNamespace())) return null;
            String name = ENCHANTMENT_NAMES.get(key.getPath());
            if (name == null) return null;
            int maxLevel = holder.value().getMaxLevel();
            if (level < 1 || level > maxLevel || level > NUMERALS.length) return null;
            return maxLevel == 1
                    ? BOOK_PREFIX + " " + name
                    : BOOK_PREFIX + " " + name + " " + NUMERALS[level - 1];
        }
        return null;
    }

    private static String potionName(String form, String rawKey) {
        String key = rawKey;
        String tier = "";
        if (key.startsWith(LONG_KEY_PREFIX)) {
            key = key.substring(LONG_KEY_PREFIX.length());
            tier = " " + EXTENDED;
        } else if (key.startsWith(STRONG_KEY_PREFIX)) {
            key = key.substring(STRONG_KEY_PREFIX.length());
            tier = " " + STRONG;
        }
        String name = POTION_NAMES.get(key);
        return name == null ? null : form + " " + name + tier;
    }
}
