package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.party.FirmLookup;
import io.paradaux.business.api.BusinessApi;
import io.paradaux.business.model.Firm;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * Finds a firm's default account by the firm's name through the Business mod's API. Business is
 * optional and may reload, so the API is looked up on each call.
 */
public final class FirmLookupImpl implements FirmLookup {

    @Override
    public @NotNull Optional<Firms> current() {
        if (!ModList.get().isLoaded("business")) {
            return Optional.empty();
        }
        BusinessApi api = BusinessBridge.api();
        if (api == null) {
            return Optional.empty();
        }
        return Optional.of(firmName -> {
            try {
                Firm firm = api.firms().getFirmByName(firmName);
                if (firm == null || Boolean.TRUE.equals(firm.getArchived()) || firm.getDefaultAccountId() == null) {
                    return OptionalInt.empty();
                }
                return OptionalInt.of(firm.getDefaultAccountId());
            } catch (RuntimeException | LinkageError failure) {
                return OptionalInt.empty();
            }
        });
    }
}
