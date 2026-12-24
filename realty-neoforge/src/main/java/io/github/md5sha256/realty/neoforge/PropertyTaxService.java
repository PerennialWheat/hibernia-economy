package io.github.md5sha256.realty.neoforge;

import io.github.md5sha256.realty.Realty;
import io.github.md5sha256.realty.database.SqlSessionWrapper;
import io.github.md5sha256.realty.database.entity.TitleHeldRegionTag;
import io.github.md5sha256.realty.party.AccountProblem;
import io.github.md5sha256.realty.party.PartyName;
import io.github.md5sha256.realty.party.PartyRefusal;
import io.github.md5sha256.realty.party.PartyResolver;
import io.github.md5sha256.realty.settings.TaxSettings;
import io.github.md5sha256.realty.tax.PropertyTaxPolicy;
import io.github.md5sha256.realty.tax.TaxPayers;
import io.github.md5sha256.realty.tax.TaxPayers.Payer;
import io.paradaux.treasury.api.TaxApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.events.TaxCycleBusEvent;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.model.tax.TaxCollection;
import io.paradaux.treasury.model.tax.TaxCycleType;
import io.paradaux.treasury.model.tax.TaxResult;
import io.paradaux.treasury.utils.Idempotency;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Daily property tax collection (taxes.yml), driven by Treasury's {@link TaxCycleBusEvent}. Plots
 * are assigned to the first matching tag rule; each rule's formula is evaluated once per owner on
 * the number of their plots in that rule; totals round down to the cent and are collected through
 * Treasury's {@link TaxApi} with a per-period dedup key.
 */
public final class PropertyTaxService {

    private static final UUID SYSTEM_UUID = new UUID(0L, 0L);
    private static final String PLUGIN_SYSTEM = "realty";
    private static final String TAX_TYPE = "property_tax";
    private static final Duration CLOSED_FIRMS_TAX_WAIT = Duration.ofSeconds(60);

    private final Realty realty;

    public PropertyTaxService(@NotNull Realty realty) {
        this.realty = realty;
    }

    public void register() {
        NeoForge.EVENT_BUS.addListener(this::onTaxCycle);
        TreasuryApi treasury = realty.treasury();
        if (treasury != null) {
            try {
                treasury.getTaxApi().registerCycleParticipant("Realty", TaxCycleType.DAILY);
            } catch (RuntimeException | LinkageError ignored) {
                // Informational only.
            }
        }
    }

    private void onTaxCycle(@NotNull TaxCycleBusEvent event) {
        if (event.getCycleType() != TaxCycleType.DAILY) {
            return;
        }
        try {
            collectDaily(event);
        } catch (Throwable failure) {
            realty.logger().log(Level.SEVERE, "Daily property tax collection failed", failure);
        }
    }

    private void collectDaily(@NotNull TaxCycleBusEvent event) {
        TaxSettings settings = realty.config().taxSettings();
        if (!settings.enabled()) {
            return;
        }
        if (!passOnClosedFirms()) {
            return;
        }
        TreasuryApi treasury = realty.treasury();
        if (treasury == null) {
            realty.logger().warning("Property tax cycle skipped: Treasury is not available");
            return;
        }
        PropertyTaxPolicy policy = PropertyTaxPolicy.compile(settings, realty.logger());

        Map<Payer, Map<String, Set<String>>> regionsByPayer = new HashMap<>();
        try (SqlSessionWrapper session = realty.database().openSession(true)) {
            for (TitleHeldRegionTag row : session.freeholdContractMapper().selectTitleHeldRegionTags()) {
                Map<String, Set<String>> regions =
                        regionsByPayer.computeIfAbsent(TaxPayers.of(row.titleHolder()), k -> new HashMap<>());
                Set<String> tags = regions.computeIfAbsent(row.worldGuardRegionId(), k -> new HashSet<>());
                if (row.tagId() != null) {
                    tags.add(row.tagId());
                }
            }
        } catch (Exception ex) {
            realty.logger().severe("Failed to load title-held regions for property tax collection: " + ex.getMessage());
            return;
        }

        Set<Payer> exempt = exemptPayers(settings);
        Instant periodStart = event.getPeriodStart();
        Integer destinationAccountId = resolveDestinationAccountId(treasury, settings.governmentAccount());
        int receivingAccountId = destinationAccountId != null
                ? destinationAccountId : event.getTaxApi().getDefaultTaxAccountId();

        List<TaxCollection> collections = new ArrayList<>();
        for (Map.Entry<Payer, Map<String, Set<String>>> payerEntry : regionsByPayer.entrySet()) {
            Payer payer = payerEntry.getKey();
            Map<String, Set<String>> regions = payerEntry.getValue();
            if (exempt.contains(payer) || payer instanceof Payer.Account account
                    && settings.exemptAccountTypes().includes(account.kind())) {
                continue;
            }
            List<Set<String>> plotTagSets = new ArrayList<>(regions.values());
            BigDecimal taxAmount = policy.taxForOwner(plotTagSets);
            if (taxAmount.signum() <= 0) {
                continue;
            }
            int plots = policy.taxablePlotCount(plotTagSets);
            OptionalInt source = payingAccountId(treasury, payer, receivingAccountId);
            if (source.isEmpty()) {
                continue;
            }
            int accountId = source.getAsInt();
            byte[] dedupKey = Idempotency.sha256(TaxPayers.dedupKey(payer, periodStart.toEpochMilli()));
            String memo = "Daily property tax (" + plots + " plots)";
            TaxCollection collection = destinationAccountId != null
                    ? TaxCollection.toAccount(accountId, destinationAccountId, taxAmount, TAX_TYPE,
                            memo, SYSTEM_UUID, PLUGIN_SYSTEM, dedupKey)
                    : TaxCollection.toDefaultAccount(accountId, taxAmount, TAX_TYPE,
                            memo, SYSTEM_UUID, PLUGIN_SYSTEM, dedupKey);
            collections.add(collection);
        }
        if (collections.isEmpty()) {
            return;
        }
        List<TaxResult> results = event.getTaxApi().collectBatch(collections);
        long collected = 0;
        long skipped = 0;
        long failed = 0;
        for (TaxResult result : results) {
            if (result.isSuccess()) {
                collected++;
            } else if (result.wasSkipped()) {
                skipped++;
            } else {
                failed++;
                if (result instanceof TaxResult.Failed f) {
                    realty.logger().warning("Property tax collection failure: " + f.errorMessage());
                }
            }
        }
        realty.logger().info("Daily property tax cycle: " + collected + " collected, " + skipped + " skipped, "
                + failed + " failed");
    }

    private @Nullable Integer resolveDestinationAccountId(TreasuryApi treasury, String accountName) {
        Account account = treasury.getGovernmentAccountByName(accountName);
        if (account == null) {
            realty.logger().warning("Configured property tax destination '" + accountName
                    + "' not found in Treasury - falling back to Treasury's default tax account");
            return null;
        }
        return account.getAccountId();
    }

    private boolean passOnClosedFirms() {
        try {
            CompletableFuture<Void> closure = realty.firmClosure().passOn();
            closure.get(CLOSED_FIRMS_TAX_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.util.concurrent.TimeoutException ex) {
            realty.logger().warning("Passing on the plots of closed firms is taking too long; collecting property tax"
                    + " without waiting for it. A closed firm that still holds plots is not charged.");
        } catch (java.util.concurrent.ExecutionException ex) {
            realty.logger().log(Level.WARNING, "Could not pass on the plots of closed firms before collecting property tax."
                    + " A closed firm that still holds plots is not charged.", ex.getCause());
        }
        return true;
    }

    private Set<Payer> exemptPayers(TaxSettings settings) {
        Set<Payer> exempt = new HashSet<>();
        settings.exemptUuids().forEach(player -> exempt.add(new Payer.Player(player)));
        PartyResolver resolver = realty.partyResolver();
        for (String name : settings.exemptParties()) {
            PartyResolver.Resolution found = switch (PartyName.parse(name)) {
                case PartyName parsed -> resolver == null
                        ? new PartyRefusal("party.unavailable", name) : resolver.resolve(parsed,
                        io.github.md5sha256.realty.party.PartyType.ALL, null);
                case PartyRefusal refusal -> refusal;
            };
            switch (found) {
                case PartyResolver.Resolution.Resolved resolved -> exempt.add(TaxPayers.of(resolved.party()));
                case PartyRefusal refusal -> realty.logger().warning("exempt-parties in taxes.yml: "
                        + refusal.describe() + " was not found or cannot be used, so it is not exempt from property tax");
            }
        }
        return exempt;
    }

    private OptionalInt payingAccountId(TreasuryApi treasury, Payer payer, int receivingAccountId) {
        OptionalInt source = switch (payer) {
            case Payer.Player player -> personalAccountId(treasury, player.id());
            case Payer.Account account -> usableAccountId(treasury, account);
        };
        return source.isPresent() && source.getAsInt() == receivingAccountId ? OptionalInt.empty() : source;
    }

    private OptionalInt personalAccountId(TreasuryApi treasury, UUID player) {
        OptionalInt personal = treasury.getAccountsByOwner(player).stream()
                .filter(account -> account.getAccountType() == AccountType.PERSONAL)
                .mapToInt(Account::getAccountId)
                .findFirst();
        if (personal.isEmpty()) {
            realty.logger().warning("No personal Treasury account found for plot owner " + player
                    + ", skipping property tax");
        }
        return personal;
    }

    private OptionalInt usableAccountId(TreasuryApi treasury, Payer.Account payer) {
        Account account = treasury.getAccountById(payer.accountId());
        if (account == null) {
            realty.logger().warning("Treasury account #" + payer.accountId()
                    + " holds plots but does not exist, skipping property tax");
            return OptionalInt.empty();
        }
        Optional<AccountProblem> problem = AccountProblem.of(account, payer.kind());
        if (problem.isPresent()) {
            realty.logger().warning("Treasury account #" + payer.accountId() + " holds plots but cannot be charged ("
                    + problem.get() + "), skipping property tax");
            return OptionalInt.empty();
        }
        return OptionalInt.of(payer.accountId());
    }
}
