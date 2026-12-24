package io.paradaux.treasury.integration;

import io.paradaux.treasury.api.BalanceDisplayApi;

import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.UUID;

/**
 * Platform-neutral Treasury placeholder resolver (the Paper PlaceholderAPI expansion
 * is a thin adapter over the same rules). {@code balance} returns the plain decimal,
 * {@code balance_commas} the grouped decimal, both from the memory-only
 * {@link BalanceDisplayApi} cache so a render never queries SQL.
 */
public final class TreasuryPlaceholders {

    private final BalanceDisplayApi balances;

    public TreasuryPlaceholders(BalanceDisplayApi balances) {
        this.balances = balances;
    }

    /** Returns the placeholder value, or {@code null} for an unknown placeholder. */
    public String onRequest(UUID player, String params) {
        if (!"balance".equals(params) && !"balance_commas".equals(params)) {
            return null;
        }
        if (player == null) {
            return "";
        }
        var balance = balances.getCachedBalance(player);
        if (balance == null) {
            return "";
        }
        balance = balance.setScale(2, RoundingMode.HALF_EVEN);
        if ("balance".equals(params)) {
            return balance.toPlainString();
        }
        return new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US)).format(balance);
    }
}
