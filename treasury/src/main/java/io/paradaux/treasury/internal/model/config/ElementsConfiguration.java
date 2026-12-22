package io.paradaux.treasury.internal.model.config;

import io.paradaux.hibernia.framework.configurator.annotations.ConfigurationComponent;
import io.paradaux.hibernia.framework.configurator.annotations.ConfigurationValue;
import lombok.Getter;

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

    /** Display name of the shared SYSTEM account that backs server shops and Elements faucet/sink operations. */
    @ConfigurationValue(path = "elements.system-account-name", defaultValue = "ChestShop System")
    private volatile String systemAccountName;
}
