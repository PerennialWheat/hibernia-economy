package io.paradaux.treasury.internal.model.config;

import io.paradaux.hibernia.framework.configurator.annotations.ConfigurationComponent;
import io.paradaux.hibernia.framework.configurator.annotations.ConfigurationValue;
import lombok.Getter;

import java.util.List;

/** Settings for the Elements: Economy shop integration. */
@ConfigurationComponent
@Getter
public class ElementsConfiguration {

    /** Sales tax percentage on player shop sales. */
    @ConfigurationValue(path = "elements.tax-amount", defaultValue = "0")
    private volatile double taxAmount;

    /** Sales tax percentage on server shop sales (paid to or from a server account). */
    @ConfigurationValue(path = "elements.server-tax-amount", defaultValue = "0")
    private volatile double serverTaxAmount;

    /** Account that funds and receives server shop trades (player name, government account name or #<base36 id>). Empty uses the shared system account. */
    @ConfigurationValue(path = "elements.server-economy-account", defaultValue = "")
    private volatile String serverEconomyAccount;

    /** UUID fallback for server-economy-account when the name does not resolve (same role as SERVER_ECONOMY_ACCOUNT_UUID). */
    @ConfigurationValue(path = "elements.server-economy-account-uuid", defaultValue = "00000000-0000-0000-0000-000000000000")
    private volatile String serverEconomyAccountUuid;

    /** Government accounts that may never back a server shop (case-insensitive). */
    @ConfigurationValue(path = "elements.government-shop-blocked-accounts", defaultValue = "")
    private volatile List<String> governmentShopBlockedAccounts;

    /** Display name of the shared SYSTEM account that backs server shops and Elements faucet/sink operations. */
    @ConfigurationValue(path = "elements.system-account-name", defaultValue = "ChestShop System")
    private volatile String systemAccountName;

    /** Mirror Elements: Economy's trades.allow_free_prices so zero-price offers sync and show in /find. */
    @ConfigurationValue(path = "elements.allow-free-prices", defaultValue = "false")
    private volatile boolean allowFreePrices;

    /** WorldGuard companion: gate shop creation on regions / the allow-shop flag. */
    @ConfigurationValue(path = "elements.worldguard.enabled", defaultValue = "false")
    private volatile boolean worldguardEnabled;

    /** Require a WorldGuard region when the companion is enabled (unless use-flag takes precedence). */
    @ConfigurationValue(path = "elements.worldguard.only-in-region", defaultValue = "true")
    private volatile boolean worldguardOnlyInRegion;

    /** Require an explicit allow-shop: allow flag instead of just any region. */
    @ConfigurationValue(path = "elements.worldguard.use-flag", defaultValue = "false")
    private volatile boolean worldguardUseFlag;

    /** Respect WorldGuard region protection (build / chest-access / use) when using or managing shops. */
    @ConfigurationValue(path = "elements.worldguard.use-protection", defaultValue = "false")
    private volatile boolean worldguardUseProtection;

    /** Whether the named government account is barred from backing shops (case-insensitive). */
    public boolean isGovernmentShopBlocked(String accountName) {
        if (accountName == null) return false;
        List<String> blocked = governmentShopBlockedAccounts;
        if (blocked == null || blocked.isEmpty()) return false;
        return blocked.stream().anyMatch(accountName::equalsIgnoreCase);
    }
}
