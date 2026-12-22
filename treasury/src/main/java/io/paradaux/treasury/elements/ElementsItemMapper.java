package io.paradaux.treasury.elements;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/** Maps NeoForge item stacks to the chestshop_shop / chestshop_sale item columns. */
public final class ElementsItemMapper {

    public record Identity(String material, String itemKey, String itemName, boolean custom, String itemData) {}

    private ElementsItemMapper() {}

    public static Identity identity(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new Identity("AIR", "AIR", "Air", false, null);
        }
        ItemStack one = stack.copyWithCount(1);
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(one.getItem());
        boolean vanilla = "minecraft".equals(id.getNamespace());
        boolean plain = ItemStack.isSameItemSameComponents(one, new ItemStack(one.getItem()));
        boolean custom = !vanilla || !plain;
        String material = vanilla ? id.getPath().toUpperCase(Locale.ROOT) : id.toString();
        String name = one.getHoverName().getString();
        String data = custom ? serialize(one) : null;
        String key = custom ? material + "#" + shortHash(data != null ? data : id.toString()) : material;
        return new Identity(material, key, name, custom, data);
    }

    /** SNBT form of the stack (components included), decoded with ItemStack.parse on the server. */
    private static String serialize(ItemStack stack) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            try {
                return stack.save(server.registryAccess()).toString();
            } catch (RuntimeException ignored) {
                // fall through to the component patch text
            }
        }
        return stack.getComponentsPatch().toString();
    }

    private static String shortHash(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 5);
        } catch (NoSuchAlgorithmException ex) {
            return Integer.toHexString(text.hashCode());
        }
    }
}
