package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.party.FirmStaff;
import io.paradaux.business.api.BusinessApi;
import io.paradaux.business.model.Firm;
import io.paradaux.business.model.FirmEmployee;
import io.paradaux.business.model.FirmRole;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Reads a firm's staff and roles through the Business mod's API. Business is optional and may
 * reload, so the API is looked up on each call.
 */
public final class FirmStaffImpl implements FirmStaff {

    private static final String UNAVAILABLE = "the Business mod is not enabled";

    @Override
    public @NotNull Result forAccount(int accountId) {
        if (!ModList.get().isLoaded("business")) {
            return new Result.Unavailable(UNAVAILABLE);
        }
        BusinessApi api = BusinessBridge.api();
        if (api == null) {
            return new Result.Unavailable("Business has not registered its API");
        }
        try {
            Firm firm = api.firms().getFirmByAccountId(accountId);
            if (firm == null) {
                return new Result.NoFirm();
            }
            boolean disbanded = Boolean.TRUE.equals(firm.getArchived());
            Map<UUID, String> roles = new HashMap<>();
            if (!disbanded) {
                for (FirmEmployee employee : api.staff().getEmployees(firm.getFirmId())) {
                    if (Boolean.TRUE.equals(employee.getCurrent())) {
                        roles.put(employee.getPlayerUuid(), employee.getRoleName());
                    }
                }
            }
            return new Result.Staff(firm.getFirmId(), disbanded, firm.getProprietorUuid(), Map.copyOf(roles),
                    Objects.requireNonNullElse(firm.getDisplayName(), "#" + firm.getFirmId()));
        } catch (RuntimeException | LinkageError failure) {
            return new Result.Unavailable("Business could not be asked: " + failure);
        }
    }

    @Override
    public @NotNull Optional<String> name(int accountId) {
        if (!ModList.get().isLoaded("business")) {
            return Optional.empty();
        }
        try {
            BusinessApi api = BusinessBridge.api();
            Firm firm = api == null ? null : api.firms().getFirmByAccountId(accountId);
            return firm == null ? Optional.empty() : Optional.ofNullable(firm.getDisplayName());
        } catch (RuntimeException | LinkageError failure) {
            return Optional.empty();
        }
    }

    @Override
    public @NotNull Optional<Set<String>> roles(int firmId) {
        if (!ModList.get().isLoaded("business")) {
            return Optional.empty();
        }
        try {
            BusinessApi api = BusinessBridge.api();
            if (api == null) {
                return Optional.empty();
            }
            return Optional.of(api.roles().getRoles(firmId).stream()
                    .map(FirmRole::getRoleName).collect(Collectors.toUnmodifiableSet()));
        } catch (RuntimeException | LinkageError failure) {
            return Optional.empty();
        }
    }
}
