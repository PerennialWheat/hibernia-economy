# NeoForge work checklist

Use the [installation guide](NEOFORGE-DEPLOY.md) for deployment and the
[feature audit](NEOFORGE-AUDIT.md) for regression evidence. The [original
checklist](https://github.com/PerennialWheat/hibernia-economy/blob/5e1c31421cb268052c74ff77ce18488a701919cd/NEOFORGE-CHECKLIST.md) preserves the detailed work log through 10E.
It is also available with `git show 5e1c3142:NEOFORGE-CHECKLIST.md`.

## Before deployment

- [ ] Reconcile the actual target backup separately. Local shop transactions 9, 11, 13 and 14 lack sale rows. No backfill.
- [ ] Retain operator review for ambiguous pending transfers. Physical power loss, storage faults and later movements between inventories remain outside the JVM restart test.
- [ ] Final modpack verification deferred by request. Repeat the visibility, inventory, recovery and load checks on the matched release before deployment.
- [ ] Review historical orphan preview rows separately with operators. The stale-capture message was corrected in 8C.

## 11A and 11B · Paper inventory and server startup

- [x] Classify 66 excluded unit files (556 annotations). Identify related tests or startup checks for 52 and record remaining assertions for all 66. The mappings do not certify equivalence.
- [x] Inventory 142 live candidates outside the ChestShop package. Track the separate mock-client test, the 65 ChestShop tests and the legacy hopper benchmark independently. See [inventory usage](NEOFORGE.md#paper-test-inventory).
- [x] Rehearse a clean boot and restart with the six pinned mods, WorldEdit and WorldGuard, a disposable world and a fresh database. Check all Flyway versions, accounting, government fixture, save and shutdown. See [server runner](NEOFORGE.md#disposable-neoforge-startup).
- [x] Declare WorldEdit and WorldGuard as required by Realty and check their server dependency metadata in the packaged jar (11H).

## 11C · Headless multiplayer

- [x] Exercise two whitelisted 1.21.1 protocol players on loopback after fresh startup and restart. Verify both UUIDs, chat, balances, denial of unauthorized account creation, self-payment and overdraft, and both payment receipts.
- [x] Verify two grants and one transfer against the six ledger postings, including stable IDs and balances after reconnect. See [local and CI instructions](NEOFORGE.md#disposable-neoforge-startup).
- [ ] Adapt remaining upstream command scenarios. Modded recipes are opaque to the driver. Keep MCP coverage for menus, inventory interactions and client compatibility.

## 11D · Treasury, Business and TreasuryAPI command coverage

- [x] Enable six upstream unit suites for directory balance lookup, Business reload errors, personal, firm and government key handlers and Explorer UI access. Share registry bootstrap across the three mods.
- [x] Exercise rejected payments, history, cross-firm account isolation, staff permissions and transitions, and personal and business key lifecycles with two non-operators.
- [x] Check five transactions, ten postings, firm balances, employment history and revoked key scopes on fresh startup and restart. See [runner instructions](NEOFORGE.md#disposable-neoforge-startup).
- [x] Follow up on the 60 exclusions and government credentials in 11H and 11I.

## 11E · Elements shops and Realty

- [x] Drive the Elements owner, pricing, anvil, buyer and confirmation menus with two protocol clients. Verify unauthorized removal fails and the buyer receives one diamond.
- [x] Select a WorldEdit region, register a WorldGuard freehold, revoke setup privileges and test deletion denial, purchase and ownership.
- [x] Verify seven transactions and fourteen postings, the shop sale and registry, physical stock, buyer inventory, authority, title and purchase history on fresh startup and restart.
- [x] Linked storage, contention and leaseholds are covered in 11F.

## 11F · Competing buyers, linked stock and leaseholds

- [x] Run three protocol players. Confirm an actual MariaDB balance lock wait, reject competing confirmation, disconnect the blocked buyer before reservation, verify rollback and allow one successful retry.
- [x] Exercise stock vault linking with a tagged vanilla chest. Check the receipt, restock, saved inventory and vault unlink after restart.
- [x] Verify rent, denied landlord extension and one tenant extension against contract, history and ledger. Check ten transactions and twenty postings on both boots.
- [x] [Hosted run 52380806350](https://github.com/PerennialWheat/hibernia-economy/actions/runs/52380806350) reproduced MariaDB error 1020 on the second PersonalParty lookup. Realty 7163e19c bounds retries to five fresh lookups with backoff. The regression tests and 1,000 rounds per party kind passed with eight callers each.
- [x] See 11G for Create storage, hopper contention and controlled crashes.

## 11G · Hopper contention, Create storage and interrupted deliveries

- [x] Hold a real balance lock while an input hopper feeds the linked chest and extraction hoppers attempt to drain the protected shop and vault. Verify the saved inventories across restart.
- [x] Bind a Create 6.0.10 item vault using a disposable server-side fixture. Exercise real hopper insertions and restocking before and after restart. Vanilla protocol clients cannot perform Create's modded handshake.
- [x] Compile the Create fixture against patched NeoForge classes first and mapped Minecraft classes second. Reproduce the slim and unpacked jar failures and verify that reversing directory order leaves the classpath unchanged.
- [x] Stop the disposable JVM after stock reservation before commit, then independently after commit before delivery. Check the physical intent, review hold, receipt, postings, balances and saved stock on recovery. See [extended checks](NEOFORGE.md#extended-storage-and-crash-verification).
- [ ] Client rendering, full modpack interactions and power loss during a world save remain outside the automated scenarios. Retain manual review for ambiguous deliveries.

## Realty through 40f85cf1

- [x] Adopt upstream's ten-attempt retry for concurrent party creation (MariaDB 1020, 1062, 1213). Keep the thread timeout assertions and configurable stress test, with 50 rounds per kind by default.
- [x] Check shutdown before reserving and before the first debit on purchases, rentals, renewals and offer instalments. Allow active payments up to 30 seconds before closing Realty's database. A timeout or ambiguous commit requires manual review.
- [x] Exercise the combined and rented-only property lists with the protocol tenant before and after restart. The NeoForge path reads lease details directly on the same worker without waiting for another task.

## Upstream through 776febfb · Developer apps

- [x] Apply Paper V79 as NeoForge V82 without changing deployed migrations. Keep developer apps and API activity logging off by default. See [rollout and command access](NEOFORGE.md#flyway-migration-numbering).
- [x] Adapt session visibility, asynchronous checks, grant suggestions, clickable decisions and API activity notices. Preserve shared grant logic and REST address parsing on Java 21.
- [x] Run the inherited developer app journey on the NeoForge stack (11J). The Paper launcher remains available upstream.

## 11H · Paper test coverage and dependency checks

- [x] Restore six Business suites covering firm services, API snapshots, info, deposits, sales bounds and aliases plus Treasury transaction commands. The seven suites executed 156 cases locally. Keep the Paper baseline and reject new exclusions above the reviewed per-module ceilings.
- [x] Verify the Realty mod descriptor and release gate against missing, optional or client-only region dependencies. Install both WorldEdit and WorldGuard.
- [ ] 20 JVM files remain excluded (8 Treasury, 10 Business, 2 TreasuryAPI). See the 12A review and `ops/paper-inventory.py` for 138 annotated test methods and related coverage. A linked scenario does not establish full parity.

## 11I · Minecraft, REST and Explorer

- [x] Verify personal and firm credentials from live Minecraft against the real REST application. Check gameplay payments, balances, firm isolation, rotation, revocation, webhook listing and invalid target rejection. Check both sides of the same payment with Explorer's production history query.
- [x] Exercise group-backed government credentials with the deployment LuckPerms jar, an explicit permission grant, two players and membership removal. Add browser coverage for losing and regaining a synchronized grant. Keep browser fixtures separate from the disposable Minecraft database.
- [ ] Preserve the [upstream stale-sync rule](wiki/government-api-keys.md) pending an upstream decision. An empty group snapshot can leave a valid government key usable after its last member is removed. Revoke affected credentials explicitly. The disposable test now checks this behavior and explicit revocation (11J).
- [x] Stage the candidate and API jars and build both container images without publishing. Keep inherited Paper, publisher and deploy workflows disabled. See [CI modes](NEOFORGE.md#continuous-verification).

## Divergence review

- [x] Record the [five-fork behavior audit](NEOFORGE-DIVERGENCES.md) and add `ops/port-check.py --divergences` for future merges.
- [ ] Before integrating Elements: Vault 1.1 (`716e75e`), reconcile overlapping registry APIs. Verify defensive item copies, two-way and free offers, capacity semantics and snapshot completeness in both source trees and test downstream compatibility.
- [ ] If using AFK salary exclusions, verify the target LuckPerms context provider reports the configured AFK value. The port reads this value and cannot infer it from player inactivity.
- [x] Review Business debit defaults and compare native grants with the Paper descriptor (11M).

## 11J · Developer apps on the NeoForge stack

- [x] Confirm government key denial with a fresh group snapshot, stale-sync warning and continued scoped access when the last member leaves, then HTTP 401 after revocation. Keep the policy issue in 11I open.
- [x] Deliver actual Minecraft decline and approval events to an isolated loopback receiver. Check HMAC, customer reference, decision, retry delay, identical retry bytes, HTTP acknowledgements and persisted attempts after a single 503.
- [x] Run all 12 upstream developer app browser tests with Chromium, Explorer, REST and NeoForge sharing one disposable database. Five players joined and the customer rejoined to confirm. Verified the $12.34 payment, both ledger entries, activity permissions, flag transitions and clean money invariants. Auth.js sessions are local fixtures. Public gateway and external identity provider tests remain separate.

## 11L · Restore upstream JVM tests

- [x] Review the 53 exclusions and restore 33 fixtures at their upstream paths. Lower the inventory ceilings and [record the 20 remaining fixtures](NEOFORGE.md#remaining-paper-fixtures-after-11l).
- [x] Cover government, fine, payment, mandate and firm commands, salary processing, tax parsing, reload rollback, first login, permission defaults and membership reconciliation.
- [x] Check revoked spy access, stale firm selections and queued reads after timeout. Exercise the opt-in deployment reporter with a mock sender.
- [x] Verify 361 cases across the restored suites (172 Treasury, 164 Business, 25 TreasuryAPI). Fail CI if any active annotated Java fixture in these modules has no executed cases.
- [x] Capture the intermittent embedded reset failure and add diagnostics (11N). Root cause remains open.
- [x] Exercise lifecycle failure cleanup, native menus and chat delivery in 11M and 11N. Keep the government credential decision under 11I separate.

## 11M · Native integration and parity

- [x] Exercise private chat with both MCP clients on an isolated NeoForge server. Verify non-member rejection, mutual delivery, dismissal, operator spy on/off, ordinary spy denial and public chat after leaving.
- [x] Open the firm chooser, select a firm, refresh the dashboard, go back and close on both clients. Retain Paper-specific sources for future merges.
- [x] Extend the headless three-player fixture with an outsider observing both public and system messages, plus a dismissed employee.
- [x] Remove seven unused fallback grants after checking the Paper allowlist, route annotations and local consumers. No direct debit route changed. Check third-party integrations that use the fallback directly.
- [x] Test a custom LuckPerms AFK key/value and disabled exclusion. Live LuckPerms exposed world, dimension type and game mode only. The target AFK provider check above is still required.

## 11N · Startup, shutdown and database diagnostics

- [x] Drain owned resources on startup errors and normal stop in Treasury, Business and TreasuryAPI. With an incompatible Elements jar, Treasury preserved the missing AsyncEscrow error and no application DB connections remained. WorldEdit kept the failed JVM alive. Confirm process exit before starting another server on the same world.
- [x] Exercise normal shutdown with matching jars and verify zero remaining application connections. The disposable server used its own world and MariaDB instance.
- [x] Verify failed reset diagnostics with a controlled MariaDB 11.4 lock. Identify the table and active transaction without retrying, then release and verify successful truncation.
- [x] Compare seed rows against the migrated snapshot before restoring. Changed rows and advanced counters still force restoration. Windows embedded tests use a disposable shared InnoDB tablespace. Two pairs of 1,500 insert/truncate cycles took 7.9–8.2 seconds shared and 22.0–25.5 seconds file-per-table, with no timeout in the isolated benchmark.
- [ ] Watch Windows MariaDB 11.4 reset timeouts. They occurred with embedded and standalone file-per-table databases on economy_players, feature_flags, firm_transfer_requests and account_balances_mat. No holder was visible after failure. A connection with an active transaction alone does not prove ownership. Capture lock instrumentation during the wait if it recurs.

## 10F · Automated verification

- [x] Adapt upstream checks for the pinned NeoForge build and reuse Economy Explorer CI. The previous browser shard failed during npm cache installation, before Playwright started.
- [x] Rebuild Explorer database types from MariaDB 10.11, rehearse upgrades with dirty data and verify money invariants and Wrapped queries.
- [x] Schedule browser tests, shared mutation checks and concurrent Realty party creation. Local PIT improved from 254/274 to 262/274 detected with the existing thresholds.
- [x] Report incoming and merged checks, excluded fixtures and JVM execution gaps. See [CI triage](NEOFORGE.md#continuous-verification).
- [x] Review retained fixtures in 11L and measure focused mutation coverage before setting thresholds in 11P. Graphical checks remain separate.

## 11O and 11P · Performance and release readiness

- [x] Measure membership writes, repeated searches, expiry scans, cold shop sorting and chunk generation versus reloads. [Read the measurements and deployment gates](NEOFORGE-READINESS.md).
- [x] Batch Realty membership changes in groups of 250 without changing transaction boundaries. Verify overlapping and duplicate grants and region isolation.
- [x] Extend mutation testing to Treasury and Business, add boundary cases and retain all three reports in full CI.
- [x] Flag overrides that remain unchanged after upstream edits and save the path report with CI results. Review the report manually before retiring an override.

## 12A and 12B · Permissions and operations

- [x] Compare 219 permission defaults and 338 annotated command aliases/routes against economy 776febfb and Realty 40f85cf1. Gate drift in CI. Check a same-file permission swap in the tool tests.
- [x] Exercise both MCP players on a disposable world. Check Realty teleport grants and denials, Business spy permissions, government root and child permissions, TreasuryAPI issuance gating and the level-four delivery gate. No keys issued.
- [x] Inventory the 20 excluded suites by method and line. See [remaining Paper cases](NEOFORGE.md#remaining-paper-fixtures-after-11l) for native tests and outstanding platform-specific behavior.
- [x] Verify reciprocal payments of $1.23 and $0.01, eight balanced postings including starting balances, and balances of $9,998.78 and $10,001.22 after restart. Detect swapped tax amounts in a separate SQL fixture.
- [x] Inspect market pressure without queueing work. Test saturation, independent previews, refusals and dispatch.
- [x] Batch WorldGuard membership saves and commit tracking once per changed plot. Test failed revocation and failed commit. Verify two additions, two removals, a mixed change, unchanged reruns and persisted membership after restart.
- [x] Reject an insert on the disposable tracking table during a membership swap. WorldGuard saved the removal and withheld the replacement. After removing the fault, the first sync granted only client2 and the next changed nothing. The changed count reflects completed plots, so inspect reported errors even when it is zero.

## Passive automation audit

- [x] Run 512 synchronized hoppers with both MCP clients, plain barrels, one and eight offers per shop, then repeat with signs off after restart. Verify physical totals, registry drain and ledger counts. See [measurements](NEOFORGE-READINESS.md#passive-automation).
### 12C ? Shop synchronization and passive automation

- [x] Reconcile Vault upstream 716e75e with the two-sided price API and restore defensive item access. Keep existing version declarations.
- [x] Test FIFO stock coalescing, failed writes, deactivation, in-flight replacements and continuing progress across 1,024 tokens. Bound catch-up bursts and yield to queued sales.
- [x] Share the notification budget across inventory changes and chunk loads. Stagger displays and indexed vault restocks. Cache controller method discovery and skip unnecessary sign-only quotes.
- [x] Verify direct slot replacement in the other half of a double chest, two shops sharing a tagged vault, simultaneous MCP purchases and automation across a recovery interval. See [12C measurements](NEOFORGE-READINESS.md#12c-shop-synchronization).

### 12D - Unattended shops and registry lifecycle

- [x] Limit display refresh to nearby players, reuse unchanged sign state and respect hidden previews on tracking. Allocate capacity probes only when a slot requires one.
- [x] Bound collection of inventory hints and give newly indexed shops a turn during the current cycle. Keep the recovery interval and worker count unchanged.
- [x] Record the oldest pending writer age in `/shop deliveries status`. Test queue replacement, retries, acknowledgement and removal.
- [x] Verify eight offers survive conversion to admin stock and back. Check independent preview settings and sign height after restart with both MCP clients.
- [x] Compare 1,024 force-loaded eight-offer shops with two MCP players nearby and 400 blocks away. See [12D measurements](NEOFORGE-READINESS.md#12d-unattended-shops).
- [x] [Profile departures and returns](NEOFORGE-READINESS.md#12d-transition-profile) with two MCP clients, cold terrain, loaded endpoints and an idle hopper removal and restoration control.

### 12E and 12F - Display and registry profiling

- [x] [Compare signs and previews independently](NEOFORGE-READINESS.md#12e-display-and-hopper-costs) with 1,024 hoppers, two clients, synchronized inserts and server network counters. Native tracking is the baseline for the follow-up below.
- [x] Skip empty display cycles when both features are off. Compare item components directly across both Elements source sets.
- [x] [Measure 10,000 physical shops](NEOFORGE-READINESS.md#12f-registry-at-10000-shops), compare active offers and stock across builds, exercise both clients' finder results and profile directory SQL.
- [x] Combine the Elements visibility and hologram updates. Verify mixed flag values and neighboring offers against MariaDB.
- [x] [Packet-only displays](NEOFORGE-READINESS.md#packet-only-shop-displays) on 1.21.1. Verify per-client visibility, tracking, unload, reconnect, respawn, dimension changes, removal and cold-start preference loading. Add headless spawn and world-entity checks.
- [ ] Watch transition traffic in crowded markets. Check compatibility if a server mod depends on native display entities or rewrites entity packets.

### 12G - Modded displays and stability

- [x] [Verify modded previews and held-item search](NEOFORGE-READINESS.md#12g-modded-displays-and-stability) with two NeoForge clients. Check unloads, reconnects, heap counts and stock recovery during a MariaDB interruption.
- [x] [Recheck the 12G findings](NEOFORGE-READINESS.md#12g-follow-up). Use synced sign fields, keep hashes out of modded held-item titles and evict preview preferences at logout. Verify a hidden viewer can reconnect without a preview flash.
- [x] Trace the remaining player to LuckPerms' expiring context cache. No independent strong path appeared in the captured heap.
- [ ] Recheck display invoker targets on Minecraft upgrades.

### 12H - Transitions and shared vaults

- [x] [Profile cold and warmed transitions](NEOFORGE-READINESS.md#12h-transitions-and-shared-vaults) with both clients, shared storage and a control with no shops. Keep save ordering unchanged.
- [x] Time-slice chunk and vault membership, exercise relinks and hot groups and check residency per vault. Verify 1,024 multi-offer shops across stack boundaries and compare stock writer ages with directory lag.
- [x] Separate listing publications, rebuilds, removals and retries from stock updates in `/shop deliveries status`. Observe pending publications with zero stock updates.
- [ ] Monitor early unload stalls. The updated build had more intervals above 50 ms during the initial six round trips. The empty registry also reproduced stalls. Repeat paired trials before attributing the difference to shop code.

## Monitoring and compatibility

- [ ] Recheck the [scheduled run failures](https://github.com/PerennialWheat/hibernia-economy/actions/runs/53169058486) on full CI. MariaDB readiness now uses the configured login over TCP. The developer-app journey failed before approval without an assertion location. Capture filtered stack locations on recurrence without logging page contents or credentials.
- [x] Compare Explorer Knip findings by file, category and symbol with the merged main revision in CI. At 5b07b8f6 all 141 findings matched 776febfb. Review new entries in the job summary. Analysis failures still fail the step.
- [x] Retain upstream Gradle wrappers. Both Elements builds fail configuration on 9.9.4 at `Problems.forNamespace`. Realty's 9.9.4 dry run configured successfully. Keep 8.10 and 9.4.0 respectively until upstream updates the build tooling.

- [ ] If a teardown lock timeout recurs, capture the failing statement and lock owner. Keep teardown separate from party creation.
- [x] Reproduced MariaDB 11.7 ER_CHECKREAD on both PersonalParty and AccountParty. The original single retry later failed in CI (see 11F), although it passed 1,000 rounds per kind with eight callers each. Repeat with `JAVA_TOOL_OPTIONS=-Drealty.partyTestRounds=1000` and `:realty-backend:test --tests '*ConcurrencyTest$NewParty*' --rerun`.
- [x] Limit CI explorer workers and use a 15-second CI test timeout. Keep local defaults and all test cases.
- [x] Classify Elements server shop routing with copied staging data and run the classification guard in NeoForge CI.
- [x] Disable inherited automatic Paper CI and publishing in fork settings. Keep upstream workflows intact. Verify six mod jars from the pinned checkouts in NeoForge CI.
- [ ] Monitor startup and forced chunk restoration on the intended modpack. One 100-tick window reached p99 84.3 ms. Investigate if stalls recur in normal play. Keep the recovery sweep for nested commands and inventory changes that bypass notifications.
- [ ] Post-release compatibility backlog · Other storage tiers, Create multiblock changes, in-place mod upgrades and optional migration tooling for legacy positional records. Reopen before release if supported gameplay demonstrates item loss or duplication.
- [ ] Revisit lease date indexes if settlement scans become material at production scale. Access changes still commit synchronously between saved revocations and grants. Measure many-region bursts before considering asynchronous writes. Preserve the ordering and recheck stale ownership before granting.
- [ ] Monitor repeated Realty search counts and cold shop sorting on production-sized data. Validate public reverse proxy limits with real traffic before tuning.

## Completed verification

- [x] 6F through 8C covered concurrent payments, interruption and recovery, storage identity, registry reloads, permissions, menus and targeted SQL profiling. See [earlier verification](NEOFORGE-AUDIT.md#earlier-verification) and the [full test record](https://github.com/PerennialWheat/hibernia-economy/blob/5e1c31421cb268052c74ff77ce18488a701919cd/NEOFORGE-AUDIT.md).

### Release scope

- [x] 8C · Final upstream parity and performance review completed. No additional release blocker identified in the tested scope.
- [x] Rolling versions · Local and CI-style builds use the economy HEAD SHA. Verified matching filenames, mod metadata, compiled constants, deployment checksums, NeoForge startup and TreasuryAPI command output. See [version rules](NEOFORGE.md#rolling-economy-versions).
- [x] Pre-8D merge · Reviewed and integrated 72 commits from `6b7e02ae` through `e1ec7bfc`. Preserved fork migrations through V75 and verified upgrade and fresh installation through V80. See [merge evidence](NEOFORGE-AUDIT.md#pre-8d-economy-merge).
- [x] 8C.5 · Passed 179 Treasury and 11 REST tests on both MariaDB 10.11 and 11.7, including all nine previously failing cases. The global setting stayed enabled on 11.7.
- [x] 8C.5 · Personal UUID labels now use the player directory in the same SQL query. Verified a single $12.34 notice from client1 on client2 and balanced simultaneous payments with no traced server-thread SQL.
- [x] 8D · Verified a clean installation and a separate backup restore with both clients. Checked ledger balance, stock, shop access, admin routing, firms and land ownership. See [release verification](NEOFORGE-AUDIT.md#8c5-and-8d-release-verification) and [installation and recovery](NEOFORGE-DEPLOY.md).
- [x] 8D · Fixed Gradle configuration cache serialization in the shared version generator for Realty's composite build. Release candidate includes the six mods, revisions, templates and checksums. Production rollout remains a separate operator decision.

### Post-8D player screens and tax reporting

- [x] Register Business for weekly reporting and verify daily Realty and weekly Business in `/tax status`.
- [x] Share locked vanilla menus, text entry and a private reader in Framework. Check the existing firm menu.
- [x] Add Realty search filters, tag selection, paging and region information. Verify simultaneous independent queries.
- [x] Add wand-based creation, editable bounds, preview, tags, eligible parent selection and confirmation. Enforce renewal permissions in both routes. Test refusal after permission changes and a double click.
- [x] Open separate Treasury Wrapped recaps on both clients and retain explicit chat pages. Test reader navigation and item handling server-side.

See [verification and limits](NEOFORGE-AUDIT.md#post-8d-player-screens). The archived 8D package predates these changes.

### 9A · Parity and player interfaces

- [x] Review the 65 excluded Paper fixtures in the three economy modules and add native coverage for balance placeholders, firm menus and membership candidates.
- [x] Exercise command gate and default permission tables and compare the placeholder resolvers with Paper.
- [x] Verify two eligible parents, particle preview, polygon creation and two search pages. Confirm the chosen parent and bounds in WorldGuard.
- [x] Check the firm chooser, public overview, staff and accounts, separate Wrapped readers, all five /find screens, and Elements player, server and auction menus.
- [x] Center sparse results and price icons. Retest absent compass commands, item preview, bid adjustments and a paid purchase on both clients.
- [x] Update the Elements CI revision and refresh the six-mod candidate. See [9A evidence](NEOFORGE-AUDIT.md#9a-parity-and-player-interfaces).

### 9A.5 Financial auditability

- [x] Reserve overlapping wallet commands for Treasury even with guard overrides.
- [x] Record source and actor context, escrow keys, transaction IDs, refunds, seller credits and collection deltas.
- [x] Exercise two-client auctions, insufficient funds, duplicate prevention, locked settlement, shutdown, manual recovery and taxed expiry. See [evidence](NEOFORGE-AUDIT.md#9a5-financial-auditability).
- [x] Add a read-only [reconciliation tool](ops/audit-elements.py) and [recovery procedure](NEOFORGE-DEPLOY.md#auction-recovery).

### Documentation

- [x] Refresh the five repository guides, public and staff Explorer documentation and [port map](wiki/neoforge.md). Preserve historical Paper procedures and release evidence.
- [x] Check Explorer Markdown rendering, internal links, admin visibility and navigation. Keep the player auction guide separate from the staff recovery procedure.

### Follow-up from the documentation and tooling review

- [x] Check the five pinned checkouts and review merge `ba1c3887`. Incoming V73–V77 are byte-identical at V76–V80. The retained ChestShop configuration page covers Elements here.
- [x] Elements Economy d8b45b9 checks expiry at admission in both trees. Unit tests cover exact equality. On an isolated 1.21.1 server slowed to 2 TPS, client1 and client2 submitted stale buy and bid confirmations 37 and 128 ms after the deadline. Both were refused. Both listings closed 4,977 ms after the deadline. Only the subsequent on-time $1 purchase and $1 bid produced Elements ledger debits. Verified one iron ingot delivered and one winning gold ingot collected, 103 distinct operation receipts including the synthetic load, and no pending journal after shutdown.
- [x] A server-thread queue resumes on the first free tick, with one journal and up to 32 synchronous closes per tick. 100 synthetic expired winning lots produced 100 unique finish receipts in a 4,999 ms first-to-last start interval, 10,000 minor units of credit and 100 items. No duplicate receipts after restart. This measures close scheduling and persistence, excluding bid placement and SQL throughput.

### Upstream through 39ebd506

- [x] Port PAR-657 Business Wrapped to the private book reader and asynchronous login reminders. Apply Paper V78 as NeoForge V81. Leave `business.wrapped` off until the operator seeds an edition.
- [x] Port PAR-658 `/baltop online [page]` with a server-thread visibility snapshot and asynchronous balance query.
- [x] Two MCP clients on a disposable V81 database verified leaderboard pagination, overflow, invisibility and console visibility. Verified disabled Wrapped, separate private books and login reminders for both proprietors, current employee access, multiple firms, revoked membership and identical unknown/non-member denials. Checked per-reader opened rows.
- [x] Verify online leaderboard filtering and rank compaction with Vanishmod 1.1.21 on an isolated server.

### 9B regression and recovery

- [x] Run backend, web, Docker database, Explorer scale and browser checks. See [9B evidence](NEOFORGE-AUDIT.md#9b-regression-and-recovery).
- [x] Exercise both MCP clients for five minutes, with opposing transfers, a taxed shop, auctions, visibility and Realty ownership checks.
- [x] Restore a matched stopped backup into a fresh database and server. Interrupt a locked collection, verify auction suspension and reconcile before one successful retry.
- [x] Fix stale auction rows and direct escrow delivery loss. Repeat 100 successful purchases, terminate the isolated JVM and count 100 items after restart. Verify seller payout once and zero unexplained escrow.
- [x] Trace the local $1.10 reporting difference to three historical tax postings. Leave historical data untouched. No region or schematic rows remained in the local Realty sample.

### Auction inventory follow-up

- [x] Protect listing deposits, single withdrawals, take-all and mixed collections with a pending journal and targeted player save. See [live recovery checks](NEOFORGE-AUDIT.md#auction-inventory-follow-up).
- [x] Force JVM exits after listing and collection, test a locked inventory receipt, verify suspension after restart, and check full inventory with both clients.
- [x] Recheck fresh taxed purchases and sales. Both reporting paths matched $1.50 overall in the disposable database. Leave the historical test records alone.

### 10A and 10B — Core economy and physical shops

- [x] Review financial admission, shared-account ordering, outage and recovery checks. Retain two transfer workers and bounded admission. Check traced SQL and profile garbage collection during mixed searches and payments.
- [x] Verify concurrent firm payments to players, government and other firms on the final build. Check balances and the firm-owned listing with both clients.
- [x] Batch eligible paying accounts in /find, keep previews read-only and apply the settlement government blocklist. Cover stale balances, overdraft limits, archived accounts, capacity and server fallbacks.
- [x] Exercise 529 shops, 12 results pages, a last-item race, hoppers and remote chunk restoration. Reuse handlers only within a synchronous read. Bound slow recovery work without losing overdue shops.
- [x] Compare 27-offer stock snapshots on a barrel, double chest, Create vault, linked vault, AE2 and Sophisticated Storage. See [measurements](NEOFORGE-AUDIT.md#10a-and-10b--core-economy-and-physical-shops).

### 10C — Business and Realty

- [x] Check firm chat against current roles for selected listeners only. Recheck both sender and recipients after revocation. Keep ownership and spy rules separate.
- [x] Reuse Treasury and Business access reads within one sync only. Keep the closed-firm pass once per periodic sync and preserve the manual failure handling.
- [x] Load static startup and reload profiles from the existing joined contract projection. Keep full placeholder resolution for dynamic flags, sign profiles and searches.
- [x] Review lease expiry and termination plans, permission indexes and tick-sliced capture. See [measurements](NEOFORGE-AUDIT.md#10c--business-and-realty).

### 10D — Explorer and Realty Web

- [x] Trace two client payments to the ledger and a disposable Explorer snapshot. Check a million-row transaction feed and the opt-in rollup benchmark.
- [x] Share counts across predefined shop directory pages, bound stale data and clamp excessive page requests. Keep arbitrary searches out of shared caches.
- [x] Check 2,501 mapped regions. Publish once per completed batch, preserve partial results on failure and prevent late failures from evicting newer responses.
- [x] Review Redis rate limits and cache expiry. See [measurements and limits](NEOFORGE-AUDIT.md#10d--explorer-and-realty-web).

### 10E — Maintenance automation

- [x] Build a six-mod candidate from pinned checkouts in one command. Verify mod IDs, target ranges, rolling version, templates, Git revisions and checksums.
- [x] Combine upstream impact reports with checks for Paper dependencies, literal commands, permissions and configuration drift. Cover the tooling in CI.
- [x] Repeat the two-client balance, Business, property and reciprocal payment smoke checks after restart. Record tick percentiles, compare a baseline and fail on traced SQL or an exceeded ceiling.
- [x] Record [test evidence and limits](NEOFORGE-AUDIT.md#10e--maintenance-automation). See the [candidate and smoke instructions](NEOFORGE.md#six-mod-release-candidate).
