# Paper test review

## 9A review

The current Gradle exclusion lists contain 25 Treasury, 31 Business and 9 TreasuryAPI tests.
All 65 original fixtures remain available for upstream merges. The earlier counts below are
historical. The new native suites exercise these portions separately.

| Paper fixture | NeoForge coverage |
|---|---|
| TreasuryPlaceholderExpansionTest | TreasuryPlaceholdersTest covers null, missing, unknown, zero, rounding and grouping. |
| BusinessPlaceholderExpansionTest | BusinessPlaceholdersTest covers names, archived firms, cache timing, stale refresh, failure, bounds and rejection. |
| MenuCommandsTest | FirmMenuAdapterTest covers archived filtering, independent data grants and revocation before rendering. Live clients checked public rendering. |
| MembershipCandidatesTest | NeoForgeMembershipCandidatesTest covers six LuckPerms cases including inheritance, node search and single-pass reads. Bukkit permission parents and defaults have no corresponding NeoForge registry. |
| WrappedDialogTest | WrappedBookTest and ReadOnlyBookTest cover literal text, pagination and navigation. Paper widget layout and reload hooks stay platform-specific. |

No native suite claims to execute the Paper plugin lifecycle or the Bukkit scheduler.
Permission default and command gate tests compare the port with retained descriptors.

## Batch two

The Treasury, Business and Treasury API plugin build lists now exclude 65 Paper fixtures.
The batch one counts below are historical. Three more Treasury suites run on Java 21.
SalesCommandTest boots the Minecraft registries with an empty mod list for a player mock.
TransactionEntryRendererTest captures the message parameters and renders the actual bundled
template. TreasuryCommandAsyncTest checks both method annotations. It does not simulate
scheduler shutdown or callback ordering.

Review baseline is NeoForge 8ca102e1. The three module build files excluded 66 Paper test files.
Three files now compile and run. The other 63 remain upstream fixtures. Each row identifies the
platform dependency or replacement that still needs coverage. A listed test is not a claim of full parity.
Use the module and filename to locate each fixture under src/test/java. Keep upstream test changes
when merging and apply the same assertions to the NeoForge adapter where the behavior still exists.

## Upstream 87eff964

Both modules run the new command gate tables and permission defaults tests. They read the
retained Paper descriptors with the framework YAML loader. Treasury also checks its actual
NeoForge default grants and classifies the Elements aliases and Wrapped pagination.
The previous inventory below describes the batch one baseline. This merge adds five
excluded Paper fixtures, bringing the count to 68.

| Fixture | Remaining platform work |
|---|---|
| Business CommandActorTest | Replace Bukkit actor, player and offline account fixtures. |
| Business FirmInfoCommandTest | Render missing proprietor and nullable archive state through a NeoForge source. |
| Business SalesCommandsBoundsTest | Exercise the new page and summary caps with a player command source. |
| Treasury FirstPlayerJoinEventTest | Simulate a NeoForge login and scheduler failure. |
| Treasury SalaryTaskTest | Supply NeoForge online players and a framework scheduler. |

## treasury

| Fixture | Review and disposition |
|---|---|
| VaultEconomyAdapterTest | Paper Vault adapter replaced by Elements. Use ElementsTransferIT and wallet tests for ledger semantics. |
| WrappedDialogTest | Paper dialog or menu event fixture. Verify the replacement controls and access checks in game. |
| BalanceCommandTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| FineCommandAuthorizationTest | FineAccessTest covers the shared membership gate. Full issue, firm and revoke routing still requires a player fixture. |
| FineCommandTest | Bukkit offline lookup and messages. Port issue, debtor checks and revoke through a command fixture. |
| GovCommandTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| PayCommandTest | Bukkit player and lookup. ElementsTransferIT covers ledger contention only. Exercise command validation separately. |
| SalesCommandTest | Running. Seven cases cover pagination, day limits and the owner perspective on trades. |
| TransactionEntryRendererTest | Running. Two cases cover signed amounts, color, literal memo text and category labels. |
| TransactionsCommandTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| TreasuryCommandAsyncTest | Running. Both admin balance and info must remain asynchronous. |
| TasklieDeploymentListenerTest | Paper service registration or plugin startup. Test the corresponding mod lifecycle and optional dependencies. |
| FeatureFlagProviderTest | Paper service registration or plugin startup. Test the corresponding mod lifecycle and optional dependencies. |
| TreasuryPlaceholderExpansionTest | Paper PlaceholderAPI and plugin lifecycle. Retain for merges. Check NeoForge optional integration startup independently. |
| TreasuryPlaceholderHookTest | Paper PlaceholderAPI and plugin lifecycle. Retain for merges. Check NeoForge optional integration startup independently. |
| TreasuryWithoutPlaceholderApiTest | Paper PlaceholderAPI and plugin lifecycle. Retain for merges. Check NeoForge optional integration startup independently. |
| MarketApiImplTest | Restored 9 tests. MarketWriterIT covers deferred dispatch, retry and replay in place of Bukkit scheduling. |
| AtomicConfigurationReloadTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| BalanceTaxConfigurationBukkitCtorTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| BalanceTaxConfigurationYamlTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| SalaryConfigurationTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| SourceIncomeTaxConfigurationBukkitCtorTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| ConfigReloadServiceImplTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| SalaryServiceImplTest | Player presence and notification delivery. Split payment or recipient selection from platform callbacks. |
| TreasuryStartupFailureTest | Paper service registration or plugin startup. Test the corresponding mod lifecycle and optional dependencies. |
| TreasuryStartupTest | Paper service registration or plugin startup. Test the corresponding mod lifecycle and optional dependencies. |
| AccountResolutionAuditTaskTest | Bukkit scheduler and sender. Test handoff, shutdown and callback ordering through the framework. |

## business

| Fixture | Review and disposition |
|---|---|
| FirmChatServiceTest | Paper chat hooks and player recipients. Test native channel delivery and audience filtering. |
| FirmChatWithoutCarbonTest | Paper chat hooks and player recipients. Test native channel delivery and audience filtering. |
| AccountTransferCommandTest | Bukkit player and lookup. ElementsTransferIT covers ledger contention only. Exercise command validation separately. |
| DirectDebitCommandsTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| FinanceCommandGateTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| FirmGateTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| FirmMemoTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| FirmReleaseNameCommandTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| MenuCommandsTest | Paper dialog or menu event fixture. Verify the replacement controls and access checks in game. |
| PublicDepositCommandTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| ReloadCommandTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| FirmNameResolverTest | Restored 5 tests for name resolution, player scope and console suggestions. |
| ShopAliasCommandTest | Bukkit command sender. Port argument, access and output assertions through a command source fixture. |
| FirmDashboardTest | Paper dialog or menu event fixture. Verify the replacement controls and access checks in game. |
| FirmMenuTest | Paper dialog or menu event fixture. Verify the replacement controls and access checks in game. |
| BusinessPlaceholderExpansionTest | Paper PlaceholderAPI and plugin lifecycle. Retain for merges. Check NeoForge optional integration startup independently. |
| BusinessPlaceholderHookTest | Paper PlaceholderAPI and plugin lifecycle. Retain for merges. Check NeoForge optional integration startup independently. |
| BusinessWithoutPlaceholderApiTest | Paper PlaceholderAPI and plugin lifecycle. Retain for merges. Check NeoForge optional integration startup independently. |
| BusinessApiImplTest | Bukkit player identities mixed with domain assertions. Separate the pure service cases before porting offline lookups. |
| BalanceTaxConfigurationBukkitCtorTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| BalanceTaxConfigurationTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| BalanceTaxConfigurationYamlTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| FirmConfigurationTest | Bukkit configuration or sender. Recreate defaults, malformed values and reload failure cases with the fork loader. |
| FirmNotificationServiceImplTest | Player presence and notification delivery. Split payment or recipient selection from platform callbacks. |
| FirmPlayerServiceImplTest | Bukkit player identities mixed with domain assertions. Separate the pure service cases before porting offline lookups. |
| FirmServiceImplTest | Bukkit player identities mixed with domain assertions. Separate the pure service cases before porting offline lookups. |
| FirmStaffServiceImplTest | Restored 56 tests with the framework scheduler and offline roster. |
| BusinessStartupTest | Paper service registration or plugin startup. Test the corresponding mod lifecycle and optional dependencies. |
| BusinessMessagesTest | Bukkit scheduler and sender. Test handoff, shutdown and callback ordering through the framework. |
| MainThreadAccessTest | Bukkit scheduler and sender. Test handoff, shutdown and callback ordering through the framework. |

## treasury-api-plugin

| Fixture | Review and disposition |
|---|---|
| BusinessKeyHandlerTest | Bukkit UI identity and permissions. Exercise access decisions with the NeoForge sender. |
| GovernmentKeyHandlerTest | Bukkit UI identity and permissions. Exercise access decisions with the NeoForge sender. |
| PersonalKeyHandlerTest | Bukkit UI identity and permissions. Exercise access decisions with the NeoForge sender. |
| UiAccessHandlerTest | Bukkit UI identity and permissions. Exercise access decisions with the NeoForge sender. |
| TreasuryAPIModuleSoftDependTest | Paper service registration or plugin startup. Test the corresponding mod lifecycle and optional dependencies. |
| TreasuryApiPermissionDefaultsTest | Bukkit permission registry or scheduler. Verify effective NeoForge grants and group updates independently. |
| GroupReconciliationTaskTest | Bukkit permission registry or scheduler. Verify effective NeoForge grants and group updates independently. |
| MembershipCandidatesTest | Bukkit permission registry or scheduler. Verify effective NeoForge grants and group updates independently. |
| ReconciliationSchedulingTest | Bukkit permission registry or scheduler. Verify effective NeoForge grants and group updates independently. |
