package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.Capability;
import com.tac5studios.elementsvault.Currency;
import com.tac5studios.elementsvault.CurrencyKind;
import io.paradaux.treasury.api.TreasuryApi;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/** Elements: Vault view of Treasury's ledger currency. Amounts are whole cents (2 decimals). */
public final class ElementsCurrency implements Currency {

    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("treasury", "credits");

    private final TreasuryApi treasury;
    private final String symbol;

    public ElementsCurrency(TreasuryApi treasury, String format) {
        this.treasury = treasury;
        this.symbol = symbolOf(format);
    }

    /** Pulls the currency mark off a decimal format such as "$#,##0.00". */
    private static String symbolOf(String format) {
        if (format == null) return "";
        String trimmed = format.trim();
        int cut = trimmed.length();
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '#' || c == '0' || c == '.' || c == ',') {
                cut = i;
                break;
            }
        }
        return trimmed.substring(0, cut).trim();
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public Component name() {
        String plural = treasury.getCurrencyNamePlural();
        return Component.literal(plural == null || plural.isBlank() ? "Credits" : plural);
    }

    @Override
    public String symbol() {
        return symbol;
    }

    @Override
    public int decimals() {
        return 2;
    }

    @Override
    public CurrencyKind kind() {
        return CurrencyKind.EXTERNAL;
    }

    @Override
    public String sourceMod() {
        return "treasury";
    }

    @Override
    public Set<Capability> capabilities() {
        return EnumSet.of(Capability.OFFLINE_READ, Capability.OFFLINE_WRITE, Capability.SHARED_ACCOUNTS, Capability.LIST_ALL);
    }

    @Override
    public Component format(BigInteger amount) {
        return Component.literal(treasury.formatAmount(ElementsIds.amount(amount)));
    }

    @Override
    public Optional<BigInteger> parse(String text) {
        if (text == null) return Optional.empty();
        String s = text.trim().replace(",", "");
        if (!symbol.isEmpty()) {
            if (s.startsWith(symbol)) s = s.substring(symbol.length()).trim();
            else if (s.endsWith(symbol)) s = s.substring(0, s.length() - symbol.length()).trim();
        }
        if (s.isEmpty()) return Optional.empty();
        try {
            BigDecimal value = new BigDecimal(s);
            if (value.signum() < 0) return Optional.empty();
            return Optional.of(ElementsIds.cents(value));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    @Override
    public ItemStack icon() {
        return new ItemStack(Items.GOLD_INGOT);
    }
}
