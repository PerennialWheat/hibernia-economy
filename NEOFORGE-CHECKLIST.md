# NeoForge work checklist

Baseline for 7A and 7B is economy 93be4d10, Realty 375f5e64, Framework 35ca975, Elements Economy 4dcf217 and Vault ada5015. Compare with economy 6b7e02ae, Realty 56098ab5, Framework bfdfb11, Elements Economy 7c50c74 and Vault 2f50634. Preserve shared upstream sources and Elements shop mechanics.

## 7A · Realty

- [x] Roll back pre-payment balance failures for buys, rentals and extensions. No blind retries after payment.
- [x] Clear prior access after successful changes, including sweeps and vacant children.
- [x] Keep buyer party and child landlord on recovered sales.
- [x] Record tests, commits and remaining risks.

## 7B · Business and Elements

- [x] Keep failed membership validation private.
- [x] Recheck staff authority and stale shop editing sessions.
- [x] Detach incompatible stock vaults when ownership changes.
- [x] Record tests, commits and remaining risks.

## Evidence through 26 December 2026

| Batch | Changes | Verification |
|---|---|---|
| 7A | Realty `bd86e469`, parent `7cf87f6f` | 876 backend tests with Docker MariaDB 11.7 and 41 NeoForge tests. The mod shadow jar built. |
| 7B | Elements Economy `1813cf6`, parent `866964e2` | Business build passed 799 tests including chat cancellation. Elements passed two authority and vault tests. The 1.21.1 jar and five versioned jar targets built with local Vault `ada5015`. |

The Gradle XML reports for these suites contained zero skips, errors or failures. Run the following from the indicated checkout. The Elements wrapper uses Java 21. For isolated builds, pass the same `-Dmaven.repo.local=<absolute-directory>` to both Elements commands.

- Realty uses `gradlew :realty-neoforge:build :realty-backend:test --rerun`. The backend suite ran against a disposable Testcontainers database. The last adapter edits were checked with the same build using the unchanged backend result.
- Hibernia uses `gradlew :business:build`. The new test boots the Minecraft registries and uses mocked server events.
- Elements Vault uses `gradlew -p versions publishToMavenLocal` for additional targets. Elements Economy uses `gradlew build`. The 1.21.1-only path uses `gradlew :jarJar :check` and the sibling Vault checkout. Restrict substitution to the unqualified Minecraft 1.21.1 Vault version to avoid mixing mappings.

## 7C · Financial recovery, shutdown and tax settlement

Economy baseline 48478ec9. Implementation 23f69770. The changes stay in Treasury. No schema migration, public Elements API change or worker count increase.

- [x] Commit principal, required tax and sale together. Refuse failed tax before inventory reservation. Defer cycle reporting and notices until commit.
- [x] Check the payment transaction, price and tax posting before accepting delivery evidence. Require all three records absent for automatic retirement of explicitly read-only unpaid intents.
- [x] Protect committed tax from stale stock updates. Allow old receipts to restore missing tax metadata with matching ledger credit. No historical backfill or automatic money or item replay.
- [x] Close admission, bound shutdown waits and finish outstanding callbacks once. Preserve evidence and report uncertain in-flight transfers for review.
- [x] Run `gradlew :treasury:build --offline` with 923 passing tests in 117 suites, zero skips and zero errors on the unchanged rerun. The first run had one MariaDB lock timeout truncating a seed table during test setup in `TaxApiCollectIT`. MariaDB tests cover failed tax, declined reservation, commit, duplicate payment and journal replay. Worker tests simulate an unresponsive driver and late completion.

## 7D · Consumers, commands and events

Economy baseline `be24cb6c`, implementation `8c6ba2d0`, upstream `6b7e02ae`. Realty `bd86e469` to `0c9b710c` against Paper `56098ab5`. Elements Economy `1813cf6` to `14a41be` against `7c50c74`. Vault and Framework stayed at their previous revisions.

- [x] Use the same visibility and live-owner rules for public Explorer and REST results, counts, suggestions and item availability. Keep historical sales and administrative records.
- [x] Order REST buy offers by unit price. Respect batch quantity, finite server stock and sell-side space. Preserve government account labels and timestamp capacity-only observations.
- [x] Keep failed Elements post-event observers from interrupting receipt and delivery handling in container and server shops. Leave preflight and genuine delivery failures intact. Update both source variants and pin the fork in CI.
- [x] Check the Treasury, Business and Treasury API route, command and permission declarations against upstream. No missing declarations found in the static comparison. Runtime permission and dispatch checks remain separate.
- [x] Match the seller's open offers before generic party resolution. Keep bare names player-only and disambiguate account IDs. Share suggestions for five seconds per seller and region. Re-read offers at execution.
- [x] Require a WorldEdit selection for creation, preserve polygons and keep registration separate. The former fallback box is disabled. Existing server configuration files were left alone.
- [x] Expose the 19 Paper cancellable event families through Realty preflight, including confirmed subregion deletion. Bridge completed actions and notifications to the NeoForge bus. Keep the locked fee quote and common source label for live and recovered purchases.
- [x] Add an upstream inventory test for new cancellable events. This detects changes in declarations. Test the behavior of each new hook separately.

### 7D verification

- Realty `gradlew build` passed 48 adapter tests and 274 web UI tests. Gradle reused the unchanged backend and web REST results (876 and 345 tests respectively). The event tests use an isolated NeoForge bus. The selection test checks a point inside the bounding box but outside the polygon.
- Elements Economy `gradlew build` passed three tests and built the 1.21.1 jar and five additional targets with local Vault artifacts. The observer test exercises a failing listener. It does not simulate an actual inventory delivery.
- Economy Explorer passed 2,585 Vitest tests in 170 files with disposable MariaDB and Redis, including integration and rollup scale checks. TypeScript and ESLint passed for the changed code. No browser screenshot run.
- The economy build and release assembly passed with the Spotless ratchet set to the 7C baseline after a Windows line-ending mismatch. The full REST suite passed 566 tests before the final finite admin stock adjustment. The first Treasury run with capacity timestamps exposed a player-shop regression. The fix limits that rule to server listings and retains the upstream assertion for unknown player stock.
- Final verification passed the default `spotlessCheck` after normalizing local line endings, the full Treasury build (923 tests), REST assembly, all 17 `ChestShopServiceIT` tests and release assembly. The SQL trace checker, release metadata and migration scripts passed 51 Node tests.

## 7D.5 · Live verification

Used both Fabric MCP clients on a disposable loopback NeoForge 21.1.268 world with MariaDB 11.7. Economy 1c8a4329, Realty 0c9b710c, Elements Economy 14a41be, Vault ada5015 and Framework 35ca975. A separate test mod cancelled selected game bus events and threw from a post-sale observer. No deployment.

- [x] Cancelled a finite purchase. Five emeralds remained in the chest and the buyer received none. A cancelled admin purchase also left balances and sales unchanged. A throwing post-sale observer still allowed one diamond, one $10 sale and one confirmation. A $20,000 purchase with $9,866.40 available was refused.
- [x] Linked the admin shop to DCGovernment. Each $4 buyback paid $3.80 net after tax. Capacity went from three to two, persisted across restart, then reached zero with one extra diamond left in inventory. REST returned unlimited stock and zero space. Explorer's real listShops query kept the buy listing and excluded the exhausted sell listing. Checked the data layer only, without browser rendering.
- [x] Fixed REST stockAt and lastSeen being eight hours early on a UTC-08 JVM. Compared the API instants with UNIX_TIMESTAMP for each shop. Both fields matched on both rows after rebuilding. All 566 REST tests passed with zero skips. REST Spotless passed.
- [x] Rejected ambiguous client2 offers ($125 personal and $135 group). The non-owner with command permission saw no seller entries. Concurrent typed selections accepted only the seller's selection of the personal offer. One acceptance event fired. Paying $125 transferred title and WorldGuard ownership to client2.
- [x] Vetoed creation, purchase, acceptance, redraw, transfer, extension and deletion, then exercised successful paths. WorldGuard persisted the four-point polygon redrawn to five points with its owner, priority and flag. Default deletion retained the polygon. Registered a lease, rented and extended for $5 each. Occupied deletion required force and explicit WorldGuard removal cleared both records. WorldEdit logged an unsupported worldedit:cui payload on selection. Verified actual geometry independently.
- [x] Firm chat excluded a bystander, included the enabled spy and returned to public chat on explicit exit. A temporarily unavailable firm table and a revoked proprietor each blocked private sends without a public fallback.
- [x] Admin conversion and demotion invalidated open item editors. Revoking operator status during price entry preserved the $10 price.
- [x] Used a barrel tagged as a stock vault in the test world. Reassigning the shop detached the old vault. Nine emeralds remained in the vault and twelve in the shop across chunk unload, return and restart. Repeat with native Create storage in 6F.

## 7E · Game-thread SQL and performance

- [x] Realty f76905b6 moved the three traced checkouts (two group account lookups and one schematic deletion) to the existing database pool. Group list also resolves names there. Administrative and subregion redraws share the capture guard and game-thread completion path.
- [x] Moved the eleven traced firm chat checkouts off the server thread. A bounded FIFO worker reads the active firm and roster once per message. Recheck the selected channel and spy permissions on delivery. The synchronous compatibility methods remain available to callers.
- [x] Business build and release assembly passed with 801 tests. Realty NeoForge build passed 49 tests. The SQL checker passed both Node tests. Both Fabric MCP clients joined a disposable NeoForge 21.1.268 world using MariaDB 11.7. The marked trace passed with zero server-thread checkouts. This covers the exercised paths only.
- [x] Verified ordered bidirectional employee chat, bystander exclusion, explicit exit, failed lookup, proprietor and employee revocation, spy withdrawal during a blocked lookup and leaving and rejoining before delivery. Group map, unchanged map, remap and list displayed the expected accounts.
- [x] Held the schematic table for six seconds during an administrative polygon redraw. Observed the blocked DELETE, refused forced capture, continued chat, removal of the 79-byte preview and successful 83-byte recapture. During a five-second firm table lock spy permission was withdrawn before delivery. Tick query samples of 100 ticks averaged 1.5 ms and 1.3 ms respectively. These are short two-client checks. No deployment.

## 6F · Storage, concurrent payments and recovery

See the [live report](NEOFORGE-AUDIT.md#batch-6f-payments-recovery-and-automation) for the isolated setups and measured limits. No deployment. Two financial workers retained.

- [x] Investigated the AE2 discrepancy. A command-populated cell had 25 diamonds while the active ME grid reported 30 before unloading. Reproduced without a shop. A hopper-installed cell retained all 30 across ten chunk cycles and restart.
- [x] Tested hopper movement, a native Create vault and upgraded Sophisticated Storage during delayed taxed settlements. Reassignment detached the native vault across chunk cycles and restart. Native modded trades used a server-side test player. Both Fabric MCP clients used the normal stack.
- [x] Exercised simultaneous menu purchases, same-shop contention, two government redirects, a business seller and parallel transfers. Verified 22 unique sale journals against payments and tax postings, saved inventories and the materialized balances.
- [x] 7C interruption follow-up. Injected a lost commit reply and committed a second sale during shutdown. Paid records survived restart, a retry was blocked and neither delivery replayed. Reconciled verified inventory deficits manually and checked that archiving moved no funds or items.
- [x] Profiled chunk loads with 400 barrel shops. Reduced game-thread history copying in Elements Economy `0bf7cc0` in both source variants. Four tests and all six build targets passed with matching Vault artifacts. Release assembly and five SQL checker and release metadata tests passed.
- [x] Ran 330 seconds at 100 transfers/s with eight chunk cycles and three database stops. All 33,000 requests finished. The 27,762 successes matched unique ledger entries with zero balance drift. Recorded 5,236 exceptional and two other unsuccessful results in the audit. No traced server-thread database checkouts.

### Open findings from 6F

- [x] 8A reproduced the AE2 discrepancy without the economy stack and verified the restart outcome.

### Registry and chunk follow-up

See [controlled reload tests](NEOFORGE-AUDIT.md#registry-recovery-and-chunk-loading-after-6f).

- [x] Suspend player and timestamped admin container listings on confirmed vanilla air. Verified 400 to 398 to 400 active listings through removal, restart and replacement. Existing unloaded stock stayed intact.
- [x] Separate registry work from world loading. Elements Economy `f529ad8` limits chunk notifications to 32 per tick with a soft 1 ms budget. Six cycles delivered all 2,400 events. The control reached 191 ms with identical barrels and no registered shops.
- [x] Remaining chunk stalls also occur without shops. Profile typical player travel before considering any wider changes to world loading.
- [x] 8A added identity checks for new vanilla containers. Legacy and modded inventories remain open below.

## Live verification still open

- [x] 8A fixed deletion of registration previews and stale captures. Historical orphans remain untouched.

- [x] Interrupt the balance read after buy, rent and extension reservation. Confirm prior title, dates, offers, history and ledger. If rollback itself fails, inspect the underlying exception and reconcile manually.
- [x] Compare live and sweep completion for personal, group and account buyers. Confirm WorldGuard, rent destinations and occupied versus vacant children after sync and restart. A failed persistent access cleanup is logged for manual repair. Verify stored grants before resyncing.

## 7F · Full regression

See the [regression report](NEOFORGE-AUDIT.md#batch-7f-full-regression) for setup, initial failures and scope.

- [x] Passed 6,937 checks across the configured Java, web, Python and Node suites after reruns. Paper-only exclusions remain documented separately.
- [x] Both Fabric MCP clients verified payment, insufficient funds, permissions, staff membership, firm chat, shop menus and taxed trades. Checked the saved shop after restart and reconciled all 22 ledger transactions.
- [x] Verified buy, rent and extension rollback after a simulated balance failure, then successful retries. Compared live and sweep ownership for three buyer types, both child occupancy states, group rent, refund, sync and restart.
- [x] Checked live Realty Web activity and contract details. All three marked server SQL trace windows passed. Profiled 500 blocks of spectator travel using JFR.
- [x] Fixed the misleading operator setup prompt when Treasury is primary in Elements Economy `5bbedf0`. Retested with both clients after restart.
- [ ] Monitor the intermittent MariaDB 11.7 new-party race and subsequent test teardown lock timeout. The full rerun and two additional focused runs passed without source changes.
- [x] 8A isolated the Explorer failures to shared cache state and reran both time zones.
- [x] Profiled forced chunk reloads in 8C. Occasional slow ticks remain possible.

## 8A · Test isolation and storage integrity

See the [8A audit](NEOFORGE-AUDIT.md#batch-8a-test-isolation-and-storage-integrity) for evidence.

- [x] Match Business test isolation to production. All 801 Business cases passed without a JDBC override.
- [x] Keep Explorer fixtures independent of ambient Redis. Continue exercising rate limits with dedicated Redis.
- [x] Delete previews transactionally and reject delayed writes after same-name recreation. Tested rollback and both MCP clients.
- [x] Refuse trades against replaced vanilla containers for new shops, including the second half of a double chest. Check registry suspension, restoration and restart.
- [x] Reproduce the AE2 command-installed cell discrepancy on a standalone server. Retain manual reconciliation for ambiguous storage.
- [ ] The 7F new-party error and teardown lock timeout did not recur. Collect the failing statement and lock owner on recurrence before changing transaction retries.
- [x] 8B verified owner chest extension, controller replacement and relinking across commit. Remaining provider limits are below.
- [ ] Review historical orphan preview rows separately with operators. The stale-capture message was corrected in 8C.
- [x] See the 8C control and registered reload profiles below.

## 8B · Financial and storage reliability

[Evidence and limitations](NEOFORGE-AUDIT.md#batch-8b-financial-and-storage-reliability)

- [x] Guard new vault registrations against controller replacement and changed links during settlement. Verify owner and non-owner commands with both clients.
- [x] Verify transaction rollback before reservation and paid manual reconciliation after commit. Four completed trades, four unique IDs, zero unbalanced transactions.
- [x] Verify native Create vault and Sophisticated Storage barrel persistence, replacement isolation and owner double-chest extension.
- [x] Build Elements Economy across versions, run eight unit tests and check three server SQL trace windows.
- [x] Keep legacy data unchanged and document opt-in upgrades. Keep two financial workers and the current sweep interval.

## 8C · Upstream parity and reload performance

[Audit and timings](NEOFORGE-AUDIT.md#batch-8c-upstream-parity-and-reload-performance)

- [x] Checked five upstream tips, retained command declarations and all 72 upstream economy migrations.
- [x] Compared unregistered barrels with 400 shops across verified unload and reload cycles. All 7,200 expected measured events arrived. Keep the existing scheduling limits.
- [x] Verified two-client concurrent payment and buy, refusal, resale, restart and Realty ownership. Nine ledger transactions balanced. Both server SQL checks passed.
- [x] Corrected Realty interrupted capture and write failure messages. Verified failure, retry and deletion on the rebuilt jar.
- [ ] Monitor startup and forced reload stalls on the intended modpack. Investigate if repeated slow ticks affect normal gameplay.

### Release scope

- [x] 8C · Final upstream parity and performance review completed. No additional release blocker identified in the tested scope.
- [x] Rolling versions · Local and CI-style builds use the economy HEAD SHA. Verified matching filenames, mod metadata, compiled constants, deployment checksums, NeoForge startup and TreasuryAPI command output. See [version rules](NEOFORGE.md#rolling-economy-versions).
- [x] Pre-8D merge · Reviewed and integrated 72 commits from `6b7e02ae` through `e1ec7bfc`. Preserved fork migrations through V75 and verified upgrade and fresh installation through V80. See [merge evidence](NEOFORGE-AUDIT.md#pre-8d-economy-merge).
- [x] 8C.5 · Passed 179 Treasury and 11 REST tests on both MariaDB 10.11 and 11.7, including all nine previously failing cases. The global setting stayed enabled on 11.7.
- [x] 8C.5 · Personal UUID labels now use the player directory in the same SQL query. Verified a single $12.34 notice from client1 on client2 and balanced simultaneous payments with no traced server-thread SQL.
- [x] 8D · Verified a clean installation and a separate backup restore with both clients. Checked ledger balance, stock, shop access, admin routing, firms and land ownership. See [release verification](NEOFORGE-AUDIT.md#8c5-and-8d-release-verification) and [installation and recovery](NEOFORGE-DEPLOY.md).
- [x] 8D · Fixed Gradle configuration cache serialization in the shared version generator for Realty's composite build. Release candidate includes the six mods, revisions, templates and checksums. Production rollout remains a separate operator decision.
- [ ] Post-release compatibility backlog · Other storage tiers, Create multiblock changes, in-place mod upgrades and optional migration tooling for legacy positional records. Reopen before release if supported gameplay demonstrates item loss or duplication.

### Post-8D player screens and tax reporting

- [x] Register Business for weekly reporting and verify daily Realty and weekly Business in `/tax status`.
- [x] Share locked vanilla menus, text entry and a private reader in Framework. Check the existing firm menu.
- [x] Add Realty search filters, tag selection, paging and region information. Verify simultaneous independent queries.
- [x] Add wand-based creation, editable bounds, preview, tags, eligible parent selection and confirmation. Enforce renewal permissions in both routes. Test refusal after permission changes and a double click.
- [x] Open separate Treasury Wrapped recaps on both clients and retain explicit chat pages. Test reader navigation and item handling server-side.

See [verification and limits](NEOFORGE-AUDIT.md#post-8d-player-screens). The archived 8D package predates these changes.

## 9A · Parity and player interfaces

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
- [ ] Investigate forced chunk restoration spikes if they recur under normal play. A 100-tick window reached p99 84.3 ms. Direct console inventory replacement can wait for recovery. Keep the fallback enabled.

### 10C — Business and Realty

- [x] Check firm chat against current roles for selected listeners only. Recheck both sender and recipients after revocation. Keep ownership and spy rules separate.
- [x] Reuse Treasury and Business access reads within one sync only. Keep the closed-firm pass once per periodic sync and preserve the manual failure handling.
- [x] Load static startup and reload profiles from the existing joined contract projection. Keep full placeholder resolution for dynamic flags, sign profiles and searches.
- [x] Review lease expiry and termination plans, permission indexes and tick-sliced capture. See [measurements](NEOFORGE-AUDIT.md#10c--business-and-realty).
- [ ] Revisit lease date indexes if settlement scans become material at production scale. Access changes still record member additions and removals synchronously. A mass membership change needs separate profiling and ordering safeguards before moving those writes.

### 10D — Explorer and Realty Web

- [x] Trace two client payments to the ledger and a disposable Explorer snapshot. Check a million-row transaction feed and the opt-in rollup benchmark.
- [x] Share counts across predefined shop directory pages, bound stale data and clamp excessive page requests. Keep arbitrary searches out of shared caches.
- [x] Check 2,501 mapped regions. Publish once per completed batch, preserve partial results on failure and prevent late failures from evicting newer responses.
- [x] Review Redis rate limits and cache expiry. See [measurements and limits](NEOFORGE-AUDIT.md#10d--explorer-and-realty-web).
- [ ] Monitor repeated Realty search counts and cold shop sorting on production-sized data. Validate public reverse proxy limits with real traffic before tuning.

### 10E — Maintenance automation

- [x] Build a six-mod candidate from pinned checkouts in one command. Verify mod IDs, target ranges, rolling version, templates, Git revisions and checksums.
- [x] Combine upstream impact reports with checks for Paper dependencies, literal commands, permissions and configuration drift. Cover the tooling in CI.
- [x] Repeat the two-client balance, Business, property and reciprocal payment smoke checks after restart. Record tick percentiles, compare a baseline and fail on traced SQL or an exceeded ceiling.
- [x] Record [test evidence and limits](NEOFORGE-AUDIT.md#10e--maintenance-automation). See the [candidate and smoke instructions](NEOFORGE.md#six-mod-release-candidate).

### Before deployment

- [ ] Reconcile the actual target backup separately. Local shop transactions 9, 11, 13 and 14 lack sale rows. No backfill.
- [ ] Retain operator review for ambiguous pending transfers. Physical power loss, storage faults and later movements between inventories remain outside the JVM restart test.
- [ ] Final modpack verification deferred by request. Repeat the visibility, inventory, recovery and load checks on the matched release before deployment. Earlier monitoring items remain open.
