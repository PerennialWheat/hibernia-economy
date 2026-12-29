# NeoForge behavior audit and merge guide

Use this register to decide what to preserve, check or retire when upstream changes.
It covers the five pinned forks. The comparison uses the **integrated upstream ancestor**
of each checkout. Later upstream commits are tracked separately until integrated.

| Checkout | Integrated upstream | Reviewed fork | Changed paths |
|---|---|---|---:|
| hibernia-economy | `776febfb` | `b6c76d6a` | 516 |
| realty | `40f85cf1` | `35c1b065` | 119 |
| hibernia-framework | `bfdfb11` | `feb469b` | 53 |
| Elements-Economy | `7c50c74` | `70c7d11` | 164 |
| Elements-Vault | `2f50634` | `850a7c9` | 49 |

Counts use `git diff --name-only BASE TIP` with rename detection. They include tests, docs,
build files and submodule pointers. A path count does not measure behavior changes.
This was a static inventory across all five trees with targeted code comparisons and review
of [previous CI evidence](https://github.com/PerennialWheat/hibernia-economy/actions/runs/52436198744).
It does not certify every branch, third-party consumer, graphical interaction or failure mode.
Auctions and final modpack testing were excluded. The stock Paper ChestShop implementation
is a reference for retained interfaces only. Elements mechanics are the approved replacement.

**How to read the tables.** Shared means the named rule matches in the reviewed code or test.
Platform means a different integration on Minecraft 1.21.1. Replacement identifies the
Elements boundary. Extension means observable fork behavior worth revisiting, without
assuming it is required or approved. Review means a remaining question or difference.
Names in the evidence column are searchable source or test names relative to the checkout.

## Decisions to revisit first

1. **Before merging Vault 1.1** compare the overlapping registry types below. No Vault merge was
   performed in this audit. Keep the CI pins paired until all three consumers build together.
2. **Before enabling government keys** retain an explicit offboarding step. The stale-sync
   fallback is shared with Paper. Changing it would be a policy change. See the REST row below.
3. **Before changing defaults** check the Business allowlist and debit route gates below.
   Keep government issuance explicit even for operators.
4. **Before deleting any fork override** compare the effect in game, SQL, API output or an
   integration test. A successful merge or identical file name alone cannot establish parity.

## Treasury, Business and common

| Class | Behavior and merge decision | Evidence and check |
|---|---|---|
| Shared | Preserve original ledger posting, firm role and account checks. A new provider must still route both sides through Treasury. The live suite checks specific balances, denied actions and firm isolation. It does not exhaust tax brackets or every role combination. | `AccountService`, `FirmBalanceTaxServiceImpl`, `ops/integration/headless/players.mjs`, `ops/money-invariants.sql`. Compare both postings, initiator and final balances. |
| Shared | The only change to `FirmBalanceTaxServiceImpl` is its logger accessor. Config loading and the cycle listener are separate adaptations. Verify proportional postings, exemptions and weekly scheduling together before inferring end-to-end equivalence. | `BalanceTaxConfiguration`, `FirmBalanceTaxListener`, `FirmBalanceTaxServiceImpl`. Compare the same bracket inputs on both platforms. |
| Review | Salary AFK detection still reads a LuckPerms context. Without a provider publishing the configured value, an idle online player can receive salary even with `skip-afk` enabled. This dependency also exists on Paper. No provider was verified on the target server. | `SalaryServiceImpl`, `LuckPermsGroupResolver.isAfk`. If using salaries, confirm the active and AFK contexts with the same role before rollout. |
| Extension | The Elements bridge resolves player routes before posting. Two workers can finish independent payments out of order. Shared players and resolved accounts serialize. Redirects, settlements and recovery have exclusive ordering. Queue admission or age can reject a request. An in-flight operation can still commit after timeout. | `MarketWriter`, `ElementsCurrencyBackend`, [limits](NEOFORGE.md#queue-limits-and-sql-regression-testing). Retest simultaneous shared and disjoint accounts, redirect changes and outages. |
| Platform | Firm chat uses NeoForge server chat and a separate ordered reader. A full 64-entry queue or failed membership lookup rejects the send privately. Switching channel, leaving or losing access can suppress pending delivery. | `FirmChatServiceImpl`, `FirmStaffMapper`. Recheck member and spy access at delivery, privacy and channel switching. |
| Platform | Firm balance placeholder reads can return blank on a cold main-thread lookup or the previous value while refreshing. Native Java resolvers do not install Bukkit PlaceholderAPI. | `BusinessPlaceholders`, [resolver behavior](NEOFORGE.md#shop-discovery-and-balance-placeholders). Compare cold, warm, archived and missing firms. |
| Platform | Firm menus use shared chest controls. Wrapped uses a virtual lectern with clickable chat fallback. Taking the book closes it without producing an item. | `FirmChestMenu`, `ReadOnlyBook`, [screens](NEOFORGE.md#player-screens-on-1211). Verify pagination, inventory safety and disabled flags. |
| Extension | Pooled SQL sessions align with the JVM clock. On newer MariaDB, the common pool also requests the locking-read semantics expected by the ledger. Compare date boundaries before changing JDBC defaults. | `LocalTimeDataSource`, `DataSourceProvider`, `DatabaseConfiguration`, [database clocks](NEOFORGE.md#database-clocks). Test expired requests, DST and a blocked locking read. |
| Shared | 11M removed seven unused default-true `business.debit.*` fallback nodes (accept, cancel, charge, list, pay, propose and reject). None appeared in the Paper descriptor or in reviewed route permission checks. Direct debit still uses `business.finance` or `business.pay`. | `BusinessPermissionDefaultsTest` checks the native set against the Paper allowlist. Check any third-party use of `BusinessPermissions.has` before upgrading. |

The literal scan counted 517 upstream command, route and permission strings in the three
economy modules, none missing and 25 added occurrences. The additions cover shop aliases,
server account and toggle routes, delivery review, find and Wrapped paging. `ChestShop.find`
moved to Treasury and retains the original ChestShop descriptor's true default. The config scan
reported no missing or changed simple upstream settings across 198 Treasury, 26 Business and
17 TreasuryAPI paths. Lists, dynamically registered nodes, permission inheritance, tab completion
and actual handler selection require separate checks.

## TreasuryAPI, REST, Explorer and migrations

| Class | Behavior and merge decision | Evidence and check |
|---|---|---|
| Shared | Government issuance needs explicit permission and account authority. With the owner check enabled, REST can accept an unrevoked group-backed key when **no membership row anywhere** is fresh within two hours. A healthy empty sync also triggers this. Removing one department's last member is insufficient if other fresh rows remain. Revoke keys explicitly on departure. | `TreasuryApiPermissions`, `JwtTokenVerifier.requireOwnerAccess`, `GovernmentKeyAccessMapper`, [policy](wiki/government-api-keys.md). The verifier diff is migration comments only. 11J reproduced fresh denial, empty-snapshot acceptance, unrelated-account denial and 401 after revocation. |
| Shared | Keep preview gating, in-game grant decisions and REST activity permissions together. Production developer apps and activity logging default off. The browser harness substitutes signed local sessions for external login. | `DeveloperAppSessions`, `DeveloperGrantServiceImpl`, `developer-apps.spec.ts`. Prior 11J ran 12 cases including the $12.34 payment. A separate receiver checked signed decline, approval, 503 retry and final attempt counts. |
| Platform | REST uses Java 21 literal-IP parsing through Netty. Continue rejecting invalid literals without resolving hostnames. Do not assume every IPv6 representation parses identically. | `ClientAddress.parseLiteral`, `Cidr`. Rerun address, proxy and webhook policy tests after dependency changes. |
| Replacement | Market reads expose Elements listings, batch stock and admin availability. Hide inactive, invisible and archived-owner shops. Explorer understands namespaced item icons and component variants use the base texture. Preserve existing API paths. | `ChestShopMapper`, `ChestShopService`, Explorer `lib/sql/market.ts`, `availability.ts`, `itemIcon.ts`. Compare multi-offer, finite, unlimited, hidden and missing-icon cases with in-game discovery. |
| Extension | Explorer recognizes Elements transfers. Its taxation copy distinguishes unpublished rates from zero. Invalid avatar sizes use the fallback size. Treat these as display/input differences when merging web changes. | `categories.ts`, `app/economy/taxation/page.tsx`, `app/api/avatar/[uuid]/route.ts`. Run Explorer unit and browser suites. |
| Extension | Flyway reserves V68, V69 and V73 for multi-offer listings, server accounts and delivery. Paper V68–70 map to V70–72 and V71–79 to V74–82. These 12 moved SQL files were byte-identical at review. Never reuse deployed numbers. | [Migration rules](NEOFORGE.md#flyway-migration-numbering), `check-migrations.mjs`. Compare contents, upgrade a populated schema, regenerate Explorer types and check every feature flag reference. |

## Elements: Economy and Elements: Vault

| Class | Behavior and merge decision | Evidence and check |
|---|---|---|
| Replacement | Treasury owns overlapping money commands and starting balances when installed, even with the general overlap guard disabled or forced on. Unique Elements commands remain. Confirm with a fresh config and an explicit override. | Economy `OverlapGuard`, `Features`, `MoneyCommands`. Check both provider-present and standalone startup. |
| Replacement | Treasury player wallets follow redirect and collision rules. Reads do not seed balances. Generic named accounts cannot open an independent Elements wallet through the Treasury backend. Firm and government shop routing must use validated shop bindings. | Treasury `ElementsCurrencyBackend`, `ElementsSaleHandler`, `ServerShopAccounts`. Recheck personal, redirected, archived, missing and unauthorized accounts. |
| Extension | Optional atomic and asynchronous provider operations coexist with synchronous compatibility methods. A provider implementing only the old API must still work. The performance guarantees of the Treasury path do not extend to arbitrary providers. | Vault `CurrencyBackend`, `EconomyService` and settlement interfaces. Verify events, receipts, declined payments, disconnects and providers without these capabilities. |
| Replacement | Two-way offers, bundles, container-backed admin shops, separate server-account routing and optional free trades affect stock, capacity, tax and menus. The free-price switch defaults off. A zero-price trade moves items without a payment or tax. | Economy `ShopRow`, `ShopSaleMath`, `ShopTrade`, `ServerShopTrade`, `TradeTable`. Run competing buyers, cancellation, insufficient stock/space and linked admin cases. |
| Extension | Stock notifications and chunk-load batches refresh listings. The 300-second recovery sweep catches missed edits. Unloaded stock can be stale. Absence is evidence for deletion only after a complete load. A missing marker can suspend a shop. | `StockChanges`, `ShopRegistryImpl`, `ElementsShopSync`, `ContainerPresence`, [storage limits](NEOFORGE.md#shop-stock-and-sale-delivery). Test partial loads, replacement blocks, double chests, hoppers and unloads. |
| Extension | Reservations, payment references and durable intent files protect settlement. Some interrupted trades require an operator to reconcile physical items. Never replay money solely because an acknowledgement is missing. | Economy `DeferredTrade`, Treasury `TradeRecovery`, [operator review](NEOFORGE.md#operator-review). Exercise crashes on each side of commit, then check inventory, sale, ledger and tax references. |
| Platform | `/find` keeps custom commands. Without a compass command, stock actions can show coordinates or an item preview. Legacy ChestShop administration and data backfill are outside scope. | Treasury `FindCommand`, `find.yml`. Verify owner visibility, both click actions and multiple offers for one block. |

### Incoming Vault 1.1 at 716e75e

**Review before merging.** The upstream commit adds a read-only shop registry. Nineteen
of its 20 changed paths already have fork differences, including the README, `EconomyService`
and eight registry types in each source tree. The remaining file is `gradle.properties`.
Path overlap is not a count of Git conflicts. Compare the two implementations directly.

- Upstream `ShopOffer.item()` returns a defensive copy. The reviewed fork copies on construction
  but its record accessor exposes the stored mutable stack in both source trees. This is a
  confirmed API difference versus incoming 1.1. Whether any live state can be affected is
  unverified. Test mutating a returned stack and rereading both the offer and registry.
- Retain upstream read-only guarantees and review `ShopType.BOTH`, per-side prices and free
  listing rules, `OfferStock.capacity`, the meaning of unlimited stock, admin ownership and
  `snapshotComplete`. Test a consumer compiled against upstream constructors and accessors.
  A convenience constructor alone does not prove binary compatibility.
- Compare `src/` with version-neutral `versions/common/` by intent. Keep generated variants
  and version declarations out of manual conflict resolution. Build Vault, Economy and
  Treasury together before updating the paired CI revisions.

## Realty, Realty Web and Framework

| Class | Behavior and merge decision | Evidence and check |
|---|---|---|
| Shared | The NeoForge adapter uses upstream party and lease logic, including firm ownership. A firm titleholder uses the account, not the person who initiated the purchase. Check purchase and resale by an authorized official, unauthorized refusal and rented properties after restart. | Realty `realty-neoforge/shared-sources.txt`, `RealtyBackendImpl`, `PartyLookupRetryTest`, [adapter test notes](realty/realty-neoforge/README.md). Recheck the shared source list whenever upstream adds a class. |
| Platform | Chest/anvil controls, wand and command flows replace newer Paper dialogs. WorldGuard and WorldEdit use NeoForge builds. Teleport search can refuse an unsafe destination. Event compatibility requires checking timing and cancellation as well as names. | `RealtyMenuTest`, `RegionCreationTest`, `SafeTeleportFinder`, `RealtyEventsTest`. Check competing offers and sign interactions with clients. |
| Platform | Group expansion uses LuckPerms, including offline users. A local inbox replaces Paper notification delivery. No Bukkit Vault fallback, CarbonChat or Plan plugin is installed by the port. Offers requiring an unavailable holding account fail. | `OfflineNotificationStoreTest`, `HoldingAccount`, `HoldingWatch`. Test restart, login delivery, missing providers and disabled holding. |
| Extension | Shutdown prevents new reservations and first debits, with up to 30 seconds for active payments. An ambiguous outcome still needs review. Captures run in tick slices and preview writes verify the region registration under lock. | `ReservationTest`, `CaptureRegistryTest`, `RealtyBackendImpl.storeSchematicIfCurrent`. Race shutdown and delete/recreate against outstanding work. |
| Extension | Realty Web remains a separate process. Map rows publish in batches after the first page. A failed earlier request cannot evict a newer cached result. | Realty Web `worldMap.ts`, `remembered.ts` and adjacent tests. Verify cancellation, partial page failure, geometry and refresh order. |
| Platform | Framework binds Brigadier, NeoForge lifecycle, scheduler and native screens. The base permission checker uses level 2 and default-true nodes. Module checks can override it. Preserve explicit-only nodes and contextual denials. | Framework `PermissionChecker`, `CommandTreeBuilder`, `HiberniaScheduler`, `ConfigurationLoader`. Test OP, non-OP, console, command suggestions, tick deferral and failed reloads. |

## Repeat at every merge

1. Read the [merge procedure](NEOFORGE.md#reviewing-an-upstream-merge). Refresh each original
   remote's `main` tracking ref first. This tool reads committed trees and never fetches.
2. Run `python -B ops/port-check.py --divergences --impact --parity --docs` before and after
   integration. Use `python -B ops/review-upstream.py REPO --merge SHA --summary` for the merge
   itself. Check revisions and CI pins even when every path list is empty.
3. Inspect incoming edits to overrides, newly changed fork differences and retired differences.
   A same-path intersection misses changes in differently named adapters and newly introduced
   Paper classes. Consult the impact report and `ops/paper-inventory.py` for those.
   A clean literal scan cannot verify equivalent access or gameplay. See the
   [open test gaps](NEOFORGE-CHECKLIST.md#11h--paper-test-coverage-and-dependency-checks). At review, 53 JVM unit files were excluded (23 Treasury, 25 Business, 5 TreasuryAPI).
4. For each affected row record the observed result, relevant source or test and the decision
   to retain, adapt or retire it. Put unresolved issues in the checklist. Re-run applicable
   tests, including the disposable suite for cross-module changes.
5. Advance only reviewed rows in the baseline table. Record the upstream merge base and
   **already committed** reviewed fork SHA before the documentation commit. Keep the table
   layout and use unambiguous Git IDs. The follow-up documentation itself can appear in the
   next diff. Do not advance a baseline solely to clear review output.

### 11L follow-up · Test-driven corrections

- Treasury and Business skip dotted bracket floors during ordinary YAML loading, preserving Paper fallback rates instead of introducing a zero rate for an unresolved path. Use integer floors. Check both BalanceTaxConfigurationYamlTest suites after config merges.
- Business MainThreadAccess cancels a still-queued read when its caller times out or is interrupted. Already running reads can finish. Preserve the server thread's interrupt state.
- TasklieDeploymentListener checks the same three Hibernia mod versions as startup. Elements has its own release cycle. Keep reporting opt-in.
- TreasuryAPI reconciliation uses the NeoForge scheduler. ReconciliationSchedulingTest covers its 200-tick initial delay and bounded interval. Paper's startup timing differs. No government credential rule changed.

### 11M and 11N · Lifecycle and runtime checks

Treasury, Business and TreasuryAPI register cleanup as resources are acquired. On failed
startup the original exception reaches NeoForge with any cleanup failures suppressed.
During ordinary shutdown each registered resource is attempted once, with pools closed
last. This covers resources handed to the mod, including Treasury's pre-injector pool.
A failure inside a provider before it returns a resource still requires provider-side cleanup.
A third-party mod can keep a failed server JVM alive. Check process exit before a restart.
