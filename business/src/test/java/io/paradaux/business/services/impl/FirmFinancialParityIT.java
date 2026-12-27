package io.paradaux.business.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import io.paradaux.business.chat.FirmChatService;
import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.internal.model.FirmRole;
import io.paradaux.business.internal.model.FirmRolePermission;
import io.paradaux.business.internal.model.config.FirmConfiguration;
import io.paradaux.business.mappers.FirmAccountsMapper;
import io.paradaux.business.mappers.FirmMapper;
import io.paradaux.business.mappers.FirmRequestMapper;
import io.paradaux.business.mappers.FirmRoleMapper;
import io.paradaux.business.mappers.FirmStaffMapper;
import io.paradaux.business.model.RolePermission;
import io.paradaux.business.services.FirmAccountService;
import io.paradaux.business.services.FirmAreaShopService;
import io.paradaux.business.services.FirmPlayerService;
import io.paradaux.business.services.FirmService;
import io.paradaux.business.services.FirmStaffService;
import io.paradaux.business.testsupport.IntegrationTestBase;
import io.paradaux.hibernia.framework.exceptions.BadCommandException;
import io.paradaux.hibernia.framework.exceptions.ConflictException;
import io.paradaux.hibernia.framework.exceptions.ExceedsLimitException;
import io.paradaux.hibernia.framework.exceptions.NoPermissionException;
import io.paradaux.hibernia.framework.exceptions.NotFoundException;
import io.paradaux.hibernia.testsupport.db.LedgerInvariants;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.internal.api.TreasuryApiImpl;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.model.economy.AccountMember;
import io.paradaux.treasury.model.economy.AccountType;
import io.paradaux.treasury.services.LedgerService;
import io.paradaux.treasury.testsupport.TestServicesModule;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.guice.MyBatisModule;

/**
 * Regression coverage for Business financial flows against the real Treasury ledger
 * and the migrated schema (same harness as {@link RealTreasuryFirmFlowsIT}).
 *
 * <p>Expected behaviour is taken from the stock Paper Business service code (identical
 * to the NeoForge source) and its existing service/integration tests. Each test also
 * benefits from the harness's post-test {@code ops/money-invariants.sql} check; the
 * final test asserts the invariant row explicitly as well.
 */
class FirmFinancialParityIT extends IntegrationTestBase {

    private static final String GOV_ACCOUNT = "DCGovernment";

    private TreasuryApi treasury;
    private FirmServiceImpl firms;
    private FirmTransactionServiceImpl transactions;
    private FirmAccountService accounts;
    private final FirmConfiguration firmConfig = mock(FirmConfiguration.class);

    @BeforeEach
    void wire() {
        Injector treasuryInjector = Guice.createInjector(
                new io.paradaux.treasury.guice.DatabaseModule(dataSource), new TestServicesModule());
        LedgerService ledger = treasuryInjector.getInstance(LedgerService.class);
        ledger.bootstrapGovernmentAccounts();
        treasury = treasuryInjector.getInstance(TreasuryApiImpl.class);

        Injector business = Guice.createInjector(
                new MyBatisModule() {
                    @Override
                    protected void initialize() {
                        environmentId("firm-financial-parity-test");
                        bindTransactionFactoryType(JdbcTransactionFactory.class);
                        addMapperClass(FirmMapper.class);
                        addMapperClass(FirmStaffMapper.class);
                        addMapperClass(FirmAccountsMapper.class);
                        addMapperClass(FirmRoleMapper.class);
                        addMapperClass(FirmRequestMapper.class);
                        addMapperClass(io.paradaux.business.mappers.DirectDebitMapper.class);
                    }
                },
                new AbstractModule() {
                    @Override
                    protected void configure() {
                        bind(DataSource.class).toInstance(dataSource);
                        bind(TreasuryApi.class).toInstance(treasury);
                        bind(io.paradaux.treasury.api.FeatureFlagApi.class).toInstance(key -> false);
                        bind(io.paradaux.business.threading.BusinessMessages.class)
                                .toInstance(mock(io.paradaux.business.threading.BusinessMessages.class));
                        bind(FirmService.class).to(FirmServiceImpl.class);
                        bind(FirmConfiguration.class).toInstance(firmConfig);
                        bind(FirmStaffService.class).toInstance(mock(FirmStaffService.class));
                        bind(FirmAccountService.class).to(FirmAccountServiceImpl.class);
                        bind(FirmAreaShopService.class).toInstance(mock(FirmAreaShopService.class));
                        bind(FirmChatService.class).toInstance(mock(FirmChatService.class));
                        bind(FirmPlayerService.class).toInstance(mock(FirmPlayerService.class));
                    }
                });
        firms = business.getInstance(FirmServiceImpl.class);
        transactions = business.getInstance(FirmTransactionServiceImpl.class);
        accounts = business.getInstance(FirmAccountService.class);
    }

    // ---- B1.2 / B1.4: withdrawal happy path and unauthorized withdrawal ----

    @Test
    void unauthorizedWithdrawalLeavesBalancesAndLedgerUnchanged() {
        UUID owner = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        Firm firm = firms.createFirm("Guarded", owner);
        int firmAccount = firm.getDefaultAccountId();
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("100.00"));

        int ownerPersonal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        int strangerPersonal = treasury.resolveOrCreatePersonal(stranger).getAccountId();
        BigDecimal firmBefore = balance(firmAccount);
        BigDecimal ownerBefore = balance(ownerPersonal);
        BigDecimal strangerBefore = balance(strangerPersonal);
        long txnsBefore = countRows("SELECT COUNT(*) FROM ledger_txns");
        long postingsBefore = countRows("SELECT COUNT(*) FROM ledger_postings");

        assertThatThrownBy(() -> transactions.withdraw(firm.getFirmId(), stranger, new BigDecimal("10.00")))
                .isInstanceOf(NoPermissionException.class);

        assertThat(balance(firmAccount)).isEqualByComparingTo(firmBefore);
        assertThat(balance(ownerPersonal)).isEqualByComparingTo(ownerBefore);
        assertThat(balance(strangerPersonal)).isEqualByComparingTo(strangerBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_txns")).isEqualTo(txnsBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_postings")).isEqualTo(postingsBefore);
    }

    // ---- B1.5: unauthorized firm payment ----

    @Test
    void unauthorizedFirmPaymentLeavesAllBalancesAndLedgerUnchanged() {
        UUID owner = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        Firm firm = firms.createFirm("Payer", owner);
        int firmAccount = firm.getDefaultAccountId();
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("100.00"));

        int ownerPersonal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        int strangerPersonal = treasury.resolveOrCreatePersonal(stranger).getAccountId();
        int recipientPersonal = treasury.resolveOrCreatePersonal(recipient).getAccountId();
        BigDecimal firmBefore = balance(firmAccount);
        BigDecimal ownerBefore = balance(ownerPersonal);
        BigDecimal strangerBefore = balance(strangerPersonal);
        BigDecimal recipientBefore = balance(recipientPersonal);
        long txnsBefore = countRows("SELECT COUNT(*) FROM ledger_txns");
        long postingsBefore = countRows("SELECT COUNT(*) FROM ledger_postings");

        assertThatThrownBy(() ->
                        transactions.payPlayer(firm.getFirmId(), recipient, stranger, new BigDecimal("10.00")))
                .isInstanceOf(NoPermissionException.class);

        assertThat(balance(firmAccount)).isEqualByComparingTo(firmBefore);
        assertThat(balance(ownerPersonal)).isEqualByComparingTo(ownerBefore);
        assertThat(balance(strangerPersonal)).isEqualByComparingTo(strangerBefore);
        assertThat(balance(recipientPersonal)).isEqualByComparingTo(recipientBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_txns")).isEqualTo(txnsBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_postings")).isEqualTo(postingsBefore);
    }

    // ---- B1.6: firm-to-player payment net changes ----

    @Test
    void firmToPlayerPaymentProducesExactNetChanges() {
        UUID owner = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        Firm firm = firms.createFirm("Refunds", owner);
        int firmAccount = firm.getDefaultAccountId();
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("100.00"));

        int ownerPersonal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        int recipientPersonal = treasury.resolveOrCreatePersonal(recipient).getAccountId();
        BigDecimal firmBefore = balance(firmAccount);
        BigDecimal ownerBefore = balance(ownerPersonal);
        BigDecimal recipientBefore = balance(recipientPersonal);

        long txnId = transactions.payPlayer(
                firm.getFirmId(), recipient, owner, new BigDecimal("25.75"), "  order   refund ");

        assertThat(balance(firmAccount)).isEqualByComparingTo(firmBefore.subtract(new BigDecimal("25.75")));
        assertThat(balance(recipientPersonal)).isEqualByComparingTo(recipientBefore.add(new BigDecimal("25.75")));
        assertThat(balance(ownerPersonal)).isEqualByComparingTo(ownerBefore);
        var txn = treasury.getTransaction(txnId);
        assertThat(txn).isNotNull();
        assertThat(txn.getMessage()).contains("order refund");
        assertThat(txn.getInitiatorUuid()).isEqualTo(owner);
        assertThat(treasury.getPostingsForTransaction(txnId))
                .extracting(p -> p.accountId())
                .containsExactlyInAnyOrder(firmAccount, recipientPersonal);
    }

    // ---- B1.8 / B1.9: archived firm and archived account restrictions ----

    @Test
    void disbandedFirmCannotPerformFinancialOperationsAndItsAccountIsArchived() {
        UUID owner = UUID.randomUUID();
        Firm firm = firms.createFirm("Defunct", owner);
        int firmAccount = firm.getDefaultAccountId();
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("100.00"));
        int ownerPersonal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        BigDecimal ownerBefore = balance(ownerPersonal);

        FirmService.DisbandResult result = firms.disbandFirm(firm.getFirmId(), owner);

        assertThat(result.complete()).isTrue();
        assertThat(balance(firmAccount)).isEqualByComparingTo("0.00");
        assertThat(balance(ownerPersonal)).isEqualByComparingTo(ownerBefore.add(new BigDecimal("100.00")));
        assertThat(treasury.getAccountById(firmAccount).isArchived()).isTrue();
        long txnsBefore = countRows("SELECT COUNT(*) FROM ledger_txns");
        long postingsBefore = countRows("SELECT COUNT(*) FROM ledger_postings");
        BigDecimal ownerAfter = balance(ownerPersonal);

        assertThatThrownBy(() -> transactions.deposit(firm.getFirmId(), owner, new BigDecimal("10.00")))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> transactions.withdraw(firm.getFirmId(), owner, new BigDecimal("10.00")))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() ->
                        transactions.payPlayer(firm.getFirmId(), owner, owner, new BigDecimal("10.00")))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() ->
                        transactions.depositToAccount(firm.getFirmId(), firmAccount, owner, new BigDecimal("10.00")))
                .isInstanceOf(BadCommandException.class);
        assertThatThrownBy(() -> transactions.payIntoFirm(firm.getFirmId(), owner, new BigDecimal("10.00")))
                .isInstanceOf(NotFoundException.class);

        assertThat(balance(firmAccount)).isEqualByComparingTo("0.00");
        assertThat(balance(ownerPersonal)).isEqualByComparingTo(ownerAfter);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_txns")).isEqualTo(txnsBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_postings")).isEqualTo(postingsBefore);
    }

    @Test
    void archivedAccountIsRejectedByEveryStockGuardedFirmMoneyPath() {
        UUID owner = UUID.randomUUID();
        Firm firm = firms.createFirm("Closedco", owner);
        int main = firm.getDefaultAccountId();
        Account extra = accounts.createAccount(firm.getFirmId(), "Reserve", owner);
        int reserve = extra.getAccountId();
        transactions.depositToAccount(firm.getFirmId(), reserve, owner, new BigDecimal("50.00"));
        treasury.archiveAccount(reserve);
        assertThat(treasury.getAccountById(reserve).isArchived()).isTrue();

        int ownerPersonal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        BigDecimal mainBefore = balance(main);
        BigDecimal reserveBefore = balance(reserve);
        BigDecimal personalBefore = balance(ownerPersonal);
        long txnsBefore = countRows("SELECT COUNT(*) FROM ledger_txns");
        long postingsBefore = countRows("SELECT COUNT(*) FROM ledger_postings");

        assertThatThrownBy(() ->
                        transactions.depositToAccount(firm.getFirmId(), reserve, owner, new BigDecimal("10.00")))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> transactions.payIntoAccount(firm.getFirmId(), reserve, owner, new BigDecimal("10.00")))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() ->
                        transactions.payPlayerFromAccount(
                                firm.getFirmId(), reserve, owner, owner, new BigDecimal("10.00")))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() ->
                        transactions.transferBetweenAccounts(
                                firm.getFirmId(), main, reserve, owner, new BigDecimal("10.00"), null))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() ->
                        transactions.transferBetweenAccounts(
                                firm.getFirmId(), reserve, main, owner, new BigDecimal("10.00"), null))
                .isInstanceOf(ConflictException.class);

        assertThat(balance(main)).isEqualByComparingTo(mainBefore);
        assertThat(balance(reserve)).isEqualByComparingTo(reserveBefore);
        assertThat(balance(ownerPersonal)).isEqualByComparingTo(personalBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_txns")).isEqualTo(txnsBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_postings")).isEqualTo(postingsBefore);
    }

    // ---- B1.10 / B1.11 / B1.12: amount rules and failed transactions ----

    @Test
    void invalidAmountsAreRejectedWithoutMovingMoneyOrWritingLedgerRows() {
        UUID owner = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        Firm firm = firms.createFirm("Amounts", owner);
        Firm other = firms.createFirm("Other", UUID.randomUUID());
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("100.00"));
        int firmAccount = firm.getDefaultAccountId();
        int personal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        int targetPersonal = treasury.resolveOrCreatePersonal(target).getAccountId();
        Account government = treasury.getGovernmentAccountByName(GOV_ACCOUNT);
        BigDecimal firmBefore = balance(firmAccount);
        BigDecimal personalBefore = balance(personal);
        BigDecimal targetBefore = balance(targetPersonal);
        BigDecimal governmentBefore = balance(government.getAccountId());
        long txnsBefore = countRows("SELECT COUNT(*) FROM ledger_txns");
        long postingsBefore = countRows("SELECT COUNT(*) FROM ledger_postings");

        for (String raw : List.of("0", "0.00", "-1", "-0.01", "0.001", "10.005", "100000000000000000.00")) {
            BigDecimal amount = new BigDecimal(raw);
            assertThatThrownBy(() -> transactions.deposit(firm.getFirmId(), owner, amount))
                    .as("deposit %s", raw)
                    .isInstanceOf(BadCommandException.class);
            assertThatThrownBy(() -> transactions.withdraw(firm.getFirmId(), owner, amount))
                    .as("withdraw %s", raw)
                    .isInstanceOf(BadCommandException.class);
            assertThatThrownBy(() -> transactions.payPlayer(firm.getFirmId(), target, owner, amount))
                    .as("payPlayer %s", raw)
                    .isInstanceOf(BadCommandException.class);
            assertThatThrownBy(() -> transactions.payFirm(firm.getFirmId(), other.getFirmId(), owner, amount))
                    .as("payFirm %s", raw)
                    .isInstanceOf(BadCommandException.class);
            assertThatThrownBy(() -> transactions.payIntoFirm(firm.getFirmId(), owner, amount))
                    .as("payIntoFirm %s", raw)
                    .isInstanceOf(BadCommandException.class);
            assertThatThrownBy(() ->
                            transactions.payAccount(firm.getFirmId(), null, government, owner, amount, null))
                    .as("payAccount %s", raw)
                    .isInstanceOf(BadCommandException.class);
        }

        assertThat(balance(firmAccount)).isEqualByComparingTo(firmBefore);
        assertThat(balance(personal)).isEqualByComparingTo(personalBefore);
        assertThat(balance(targetPersonal)).isEqualByComparingTo(targetBefore);
        assertThat(balance(government.getAccountId())).isEqualByComparingTo(governmentBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_txns")).isEqualTo(txnsBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_postings")).isEqualTo(postingsBefore);
    }

    @Test
    void fractionalAmountsFollowExactCentRulesAndConserveValue() {
        UUID owner = UUID.randomUUID();
        Firm firm = firms.createFirm("Cents", owner);
        int firmAccount = firm.getDefaultAccountId();
        int personal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        BigDecimal personalStart = balance(personal);
        BigDecimal firmStart = balance(firmAccount);

        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("12.34"));
        transactions.withdraw(firm.getFirmId(), owner, new BigDecimal("0.01"));
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("10.500")); // trailing zero = 10.50
        transactions.payPlayer(firm.getFirmId(), UUID.randomUUID(), owner, new BigDecimal("0.02"));

        assertThat(balance(firmAccount)).isEqualByComparingTo(firmStart.add(new BigDecimal("22.81")));
        assertThat(balance(personal)).isEqualByComparingTo(personalStart.subtract(new BigDecimal("22.83")));
        assertThat(balance(firmAccount).add(balance(personal)))
                .isEqualByComparingTo(firmStart.add(personalStart).subtract(new BigDecimal("0.02")));
        assertThatThrownBy(() -> transactions.deposit(firm.getFirmId(), owner, new BigDecimal("0.001")))
                .isInstanceOf(BadCommandException.class);
    }

    @Test
    void insufficientFundsAndFailedAuthorizationLeaveLedgerRowsUnchanged() {
        UUID owner = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        Firm firm = firms.createFirm("Failsafe", owner);
        int firmAccount = firm.getDefaultAccountId();
        int personal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        int strangerPersonal = treasury.resolveOrCreatePersonal(stranger).getAccountId();
        BigDecimal firmBefore = balance(firmAccount);
        BigDecimal personalBefore = balance(personal);
        BigDecimal strangerBefore = balance(strangerPersonal);
        long txnsBefore = countRows("SELECT COUNT(*) FROM ledger_txns");
        long postingsBefore = countRows("SELECT COUNT(*) FROM ledger_postings");

        // Personal has the 10,000 starting balance; 10,000.01 is insufficient.
        assertThatThrownBy(() -> transactions.deposit(firm.getFirmId(), owner, new BigDecimal("10000.01")))
                .isInstanceOf(ExceedsLimitException.class);
        // Firm has 0; any positive withdrawal is insufficient for the owner.
        assertThatThrownBy(() -> transactions.withdraw(firm.getFirmId(), owner, new BigDecimal("0.01")))
                .isInstanceOf(ExceedsLimitException.class);
        // Unauthorized actor with no account access is rejected before any transfer.
        assertThatThrownBy(() -> transactions.withdraw(firm.getFirmId(), stranger, new BigDecimal("0.01")))
                .isInstanceOf(NoPermissionException.class);

        assertThat(balance(firmAccount)).isEqualByComparingTo(firmBefore);
        assertThat(balance(personal)).isEqualByComparingTo(personalBefore);
        assertThat(balance(strangerPersonal)).isEqualByComparingTo(strangerBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_txns")).isEqualTo(txnsBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_postings")).isEqualTo(postingsBefore);
    }

    // ---- B1.13: losing a role permission revokes money access ----

    @Test
    void staffMemberWhoLosesFinancialRolePermissionCanNoLongerWithdraw() {
        UUID owner = UUID.randomUUID();
        UUID clerk = UUID.randomUUID();
        Firm firm = firms.createFirm("Roleco", owner);
        int firmAccount = firm.getDefaultAccountId();
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("100.00"));
        int clerkPersonal = treasury.resolveOrCreatePersonal(clerk).getAccountId();

        FirmRoleMapper roleMapper = mapper(FirmRoleMapper.class);
        FirmStaffMapper staffMapper = mapper(FirmStaffMapper.class);
        roleMapper.insertRole(new FirmRole(firm.getFirmId(), "Clerk", 50));
        roleMapper.addRolePermission(new FirmRolePermission(
                firm.getFirmId(), "Clerk", RolePermission.FINANCIAL));
        staffMapper.insertEmployment(firm.getFirmId(), clerk.toString(), "Clerk", owner.toString());
        accounts.reconcileLinkedAccounts();

        assertThat(treasury.canAccessAccount(clerk, firmAccount)).isTrue();
        assertThat(treasury.getMembers(firmAccount))
                .extracting(AccountMember::getMemberUuid)
                .contains(clerk);

        long firstWithdrawal = transactions.withdraw(firm.getFirmId(), clerk, new BigDecimal("10.00"));
        assertThat(firstWithdrawal).isPositive();
        assertThat(balance(firmAccount)).isEqualByComparingTo("90.00");
        assertThat(balance(clerkPersonal)).isEqualByComparingTo("10010.00");

        // Remove the FINANCIAL grant (which carries MONEY_SPEND) and reconcile as the
        // production role-edit path does after change_firm_role.
        assertThat(roleMapper.deleteRolePermission(firm.getFirmId(), "Clerk", RolePermission.FINANCIAL))
                .isOne();
        accounts.syncAllFirmAccounts(firm.getFirmId());

        assertThat(treasury.canAccessAccount(clerk, firmAccount)).isFalse();
        assertThat(treasury.getMembers(firmAccount))
                .extracting(AccountMember::getMemberUuid)
                .doesNotContain(clerk);
        long txnsBefore = countRows("SELECT COUNT(*) FROM ledger_txns");
        long postingsBefore = countRows("SELECT COUNT(*) FROM ledger_postings");

        assertThatThrownBy(() -> transactions.withdraw(firm.getFirmId(), clerk, new BigDecimal("10.00")))
                .isInstanceOf(NoPermissionException.class);

        assertThat(balance(firmAccount)).isEqualByComparingTo("90.00");
        assertThat(balance(clerkPersonal)).isEqualByComparingTo("10010.00");
        assertThat(countRows("SELECT COUNT(*) FROM ledger_txns")).isEqualTo(txnsBefore);
        assertThat(countRows("SELECT COUNT(*) FROM ledger_postings")).isEqualTo(postingsBefore);
    }

    // ---- B1.14: changing the default account redirects future payments ----

    @Test
    void switchingDefaultAccountDirectsFuturePaymentsAndWithdrawalsToThatAccount() {
        UUID owner = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        Firm firm = firms.createFirm("Switchco", owner);
        int main = firm.getDefaultAccountId();
        Account reserve = accounts.createAccount(firm.getFirmId(), "Reserve", owner);
        int reserveId = reserve.getAccountId();
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("100.00"));
        int ownerPersonal = treasury.resolveOrCreatePersonal(owner).getAccountId();
        int recipientPersonal = treasury.resolveOrCreatePersonal(recipient).getAccountId();
        BigDecimal ownerBefore = balance(ownerPersonal);
        BigDecimal recipientBefore = balance(recipientPersonal);

        accounts.setDefaultAccount(firm.getFirmId(), reserveId, owner);
        assertThat(firms.getFirmById(firm.getFirmId()).getDefaultAccountId()).isEqualTo(reserveId);

        // Future deposits/withdrawals/payments resolve the new default account.
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("50.00"));
        transactions.payPlayer(firm.getFirmId(), recipient, owner, new BigDecimal("30.00"));
        transactions.withdraw(firm.getFirmId(), owner, new BigDecimal("20.00"));

        assertThat(balance(main)).isEqualByComparingTo("100.00");
        assertThat(balance(reserveId)).isEqualByComparingTo("0.00");
        assertThat(balance(recipientPersonal)).isEqualByComparingTo(recipientBefore.add(new BigDecimal("30.00")));
        assertThat(balance(ownerPersonal))
                .isEqualByComparingTo(ownerBefore.subtract(new BigDecimal("50.00")).add(new BigDecimal("20.00")));
    }

    // ---- B1.15: ledger invariants explicitly hold ----

    @Test
    void ledgerInvariantsHoldAfterMixedFirmActivity() {
        UUID owner = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        Firm firm = firms.createFirm("Invariant", owner);
        Firm other = firms.createFirm("Counterparty", UUID.randomUUID());
        transactions.deposit(firm.getFirmId(), owner, new BigDecimal("500.00"));
        transactions.payPlayer(firm.getFirmId(), recipient, owner, new BigDecimal("125.50"));
        transactions.payFirm(firm.getFirmId(), other.getFirmId(), owner, new BigDecimal("74.50"));
        transactions.withdraw(firm.getFirmId(), owner, new BigDecimal("100.00"));

        LedgerInvariants.Result result = LedgerInvariants.check(dataSource);
        assertThat(result.ok())
                .as("money invariants: %s", result.counters())
                .isTrue();
        assertThat(result.globalSum()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(result.count("unbalanced_txns")).isZero();
        assertThat(result.count("mat_mismatches")).isZero();
        assertThat(result.count("illegal_negative_accounts")).isZero();
    }

    // ---- helpers ----

    private BigDecimal balance(int accountId) {
        return treasury.getBalanceByAccountId(accountId);
    }

    private long countRows(String sql) {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet result = statement.executeQuery()) {
            result.next();
            return result.getLong(1);
        } catch (Exception e) {
            throw new IllegalStateException("Failed query: " + sql, e);
        }
    }
}
