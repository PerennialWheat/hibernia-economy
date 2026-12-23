package io.paradaux.treasury.elements;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Shared ids and conversions for the Elements integration. */
public final class ElementsIds {

    /** Synthetic account UUIDs encode a Treasury account id in the low word. */
    public static final long ACCOUNT_UUID_MSB = 0xC5B0000000000000L;
    public static final UUID CHESTSHOP_SYSTEM_UUID = new UUID(0xC5B0FFFFFFFFFFFEL, 0xFFFFFFFFFFFFFFFEL);

    private ElementsIds() {}

    public static boolean isAccountUuid(UUID uuid) {
        return uuid != null && uuid.getMostSignificantBits() == ACCOUNT_UUID_MSB;
    }

    public static UUID toAccountUuid(int accountId) {
        return new UUID(ACCOUNT_UUID_MSB, accountId);
    }

    public static int accountIdFromUuid(UUID uuid) {
        return (int) uuid.getLeastSignificantBits();
    }

    /** Treasury amounts are DECIMAL(19,2); Elements Money is whole cents. */
    public static BigInteger cents(BigDecimal amount) {
        if (amount == null) return BigInteger.ZERO;
        return amount.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toBigIntegerExact();
    }

    public static BigDecimal amount(BigInteger cents) {
        return new BigDecimal(cents == null ? BigInteger.ZERO : cents).movePointLeft(2);
    }

    /** Legacy world name for a dimension key (ChestShop tables store Bukkit world names). */
    public static String worldName(ResourceKey<Level> dimension) {
        if (dimension == null) return "world";
        var loc = dimension.location();
        if ("minecraft".equals(loc.getNamespace())) {
            return switch (loc.getPath()) {
                case "overworld" -> "world";
                case "the_nether" -> "world_nether";
                case "the_end" -> "world_the_end";
                default -> loc.getPath();
            };
        }
        return loc.toString();
    }

    /**
     * Stable world id derived from the dimension key, so two overworld-type dimensions never
     * collide and a rename of the world name cannot merge their shops.
     */
    public static UUID worldUuid(ResourceKey<Level> dimension) {
        String key = dimension == null ? "minecraft:overworld" : dimension.location().toString();
        return UUID.nameUUIDFromBytes(("elements_economy:dimension:" + key).getBytes(StandardCharsets.UTF_8));
    }
}
