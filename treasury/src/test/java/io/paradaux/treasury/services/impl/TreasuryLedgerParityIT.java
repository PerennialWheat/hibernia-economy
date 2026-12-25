package io.paradaux.treasury.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import io.paradaux.treasury.internal.model.config.SalaryConfiguration;
import io.paradaux.treasury.internal.model.salary.SalaryPayment;
import io.paradaux.treasury.internal.utils.TreasuryConstants;
import io.paradaux.treasury.mappers.AccountRedirectMapper;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.model.economy.TransferRequest;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.EconomyNotifier;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.services.MembershipService;
import io.paradaux.treasury.testsupport.IntegrationTestBase;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Regression coverage for Treasury balance/account integrity behaviours not already
 * pinned by {@code LedgerServiceTransferIT}, {@code LedgerServiceBreadthIT},
 * {@code TreasuryApiImplContractIT}, {@code TaxApiCollectIT} or
 * {@code AccountRedirectMapperIT}: salary period idempotency, redirect-aware display
 * balances, and government-account authorization.
 */
class TreasuryLedgerParityIT extends IntegrationTestBase {

    private LedgerService ledger;
    private AccountService accounts;
    private MembershipService memberships;

    @BeforeEach
    void setUp() {
        ledger = injector.getInstance(LedgerService.class);
        accounts = injector.getInstance(AccountService.class);
        memberships = injector.getInstance(MembershipService.class);
        ledger.bootstrapGovernmentAccounts();
    }

    // ---- repeated salary processing for the same period ------------------------

    @Test
    void salaryPayoutIsIdempotentWithinThePeriodAndPaysAgainNextPeriod() {
        UUID player = UUID.randomUUID();
        ledger.resolveOrCreatePersonal(player);
        int personal = accounts.getPersonalAccountId(player);
        BigDecimal starting = accounts.getBalanceReadOnly(personal);

        SalaryConfiguration config = SalaryConfiguration.forTesting(
                true, "DCGovernment", 900L, Map.of("senator", new BigDecimal("65.00")));
        EconomyNotifier notifier = mock(EconomyNotifier.class);
        List<SalaryPayment> plan = List.of(new SalaryPayment(player, "senator", new BigDecimal("65.00")));
        Instant period = Instant.parse("2026-01-01T00:00:00Z");

        SalaryServiceImpl firstRun = salaryService(config, notifier, Clock.fixed(period, ZoneOffset.UTC));
        assertThat(firstRun.payout(plan)).isEqualTo(1);
        assertThat(accounts.getBalanceReadOnly(personal)).isEqualByComparingTo(starting.add(new BigDecimal("65.00")));

        // A retry or overlapping manual run in the same 900s bucket collapses onto
        // the same ledger dedup key: no second transfer, no second notification.
        SalaryServiceImpl retry = salaryService(config, notifier, Clock.fixed(period.plusSeconds(899), ZoneOffset.UTC));
        assertThat(retry.payout(plan)).isZero();
        assertThat(accounts.getBalanceReadOnly(personal)).isEqualByComparingTo(starting.add(new BigDecimal("65.00")));

        // The next period has a new bucket and pays once more.
        SalaryServiceImpl nextPeriod =
                salaryService(config, notifier, Clock.fixed(period.plusSeconds(900), ZoneOffset.UTC));
        assertThat(nextPeriod.payout(plan)).isEqualTo(1);
        assertThat(accounts.getBalanceReadOnly(personal))
                .isEqualByComparingTo(starting.add(new BigDecimal("130.00")));
        verify(notifier, times(2)).notifySalaryPaid(eq(player), any(BigDecimal.class));
        assertThat(countRows("SELECT COUNT(*) FROM ledger_txns WHERE plugin_system = 'treasury-salary'"))
                .isEqualTo(2);
    }

    // ---- account redirection ---------------------------------------------------

    @Test
    void redirectedUuidDisplayBalanceReadsTargetAccountWithoutCreatingAPersonalAccount() throws Exception {
        UUID legacy = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        Account target = accounts.createAccount(AccountType.GOVERNMENT, UUID.randomUUID(), "Redirect Target");
        Account starting = accounts.getGovernmentAccountByName("starting-balances");
        ledger.transfer(new TransferRequest(
                starting.getAccountId(),
                target.getAccountId(),
                new BigDecimal("50.00"),
                "seed redirect target",
                TreasuryConstants.VIRTUAL_TREASURY_INITIATOR,
                null,
                "test",
                null));
        injector.getInstance(AccountRedirectMapper.class).upsertRedirect(legacy, target.getAccountId(), "test");

        assertThat(accounts.findRedirectedAccount(legacy)).contains(target.getAccountId());
        Map<UUID, BigDecimal> display = accounts.getDisplayBalances(List.of(legacy, fresh));
        assertThat(display.get(legacy)).isEqualByComparingTo("50.00");
        assertThat(display.get(fresh)).isEqualByComparingTo("0.00");
        // Reading a redirected UUID's balance must not mint a PERSONAL account for it.
        assertThat(accounts.findPersonalAccountId(legacy)).isNull();
        assertThat(accounts.findPersonalAccountId(fresh)).isNull();
    }

    // ---- government versus personal authorization ------------------------------

    @Test
    void governmentAccountRequiresAnAuthorizerWhilePersonalOwnerCanSpendDirectly() {
        UUID govOwner = UUID.randomUUID();
        Account gov = accounts.createAccount(AccountType.GOVERNMENT, govOwner, "Restricted Dept");
        Account starting = accounts.getGovernmentAccountByName("starting-balances");
        ledger.transfer(new TransferRequest(
                starting.getAccountId(),
                gov.getAccountId(),
                new BigDecimal("100.00"),
                "seed gov",
                TreasuryConstants.VIRTUAL_TREASURY_INITIATOR,
                null,
                "test",
                null));
        // Flip the flag after funding so the seed itself needs no authorizer.
        accounts.updateAccount(accounts.getAccountById(gov.getAccountId()).withRequiresAuthorization(true));

        UUID recipient = UUID.randomUUID();
        int recipientPersonal = ledger.resolveOrCreatePersonal(recipient).getAccountId();

        assertThatThrownBy(() -> ledger.transfer(new TransferRequest(
                        gov.getAccountId(),
                        recipientPersonal,
                        new BigDecimal("10.00"),
                        "unauthorized gov spend",
                        UUID.randomUUID(),
                        null,
                        "test",
                        null)))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("Authorizer required");
        assertThat(accounts.getBalanceReadOnly(gov.getAccountId())).isEqualByComparingTo("100.00");

        UUID authorizer = UUID.randomUUID();
        memberships.addMember(gov.getAccountId(), authorizer, authorizer);
        memberships.addAuthorizer(gov.getAccountId(), authorizer, authorizer);
        ledger.transfer(new TransferRequest(
                gov.getAccountId(),
                recipientPersonal,
                new BigDecimal("10.00"),
                "authorized gov spend",
                authorizer,
                authorizer,
                "test",
                null));
        assertThat(accounts.getBalanceReadOnly(gov.getAccountId())).isEqualByComparingTo("90.00");
        assertThat(accounts.getBalanceReadOnly(recipientPersonal)).isEqualByComparingTo("10010.00");

        // A personal account (no authorization flag) moves money with its owner as initiator.
        UUID personalOwner = UUID.randomUUID();
        int personal = ledger.resolveOrCreatePersonal(personalOwner).getAccountId();
        ledger.transfer(new TransferRequest(
                personal,
                recipientPersonal,
                new BigDecimal("5.00"),
                "personal spend",
                personalOwner,
                null,
                "test",
                null));
        assertThat(accounts.getBalanceReadOnly(personal)).isEqualByComparingTo("9995.00");
        assertThat(accounts.getBalanceReadOnly(recipientPersonal)).isEqualByComparingTo("10015.00");
    }

    private SalaryServiceImpl salaryService(
            SalaryConfiguration config, EconomyNotifier notifier, Clock clock) {
        return new SalaryServiceImpl(config, accounts, ledger, notifier, new NoopGroupResolver(), clock);
    }

    private long countRows(String sql) {
        try (var c = dataSource.getConnection();
                var st = c.createStatement();
                var rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
