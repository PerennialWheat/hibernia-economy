# NeoForge 1.21.1 feature audit

Use the [work checklist](NEOFORGE-CHECKLIST.md) for outstanding checks and
[installation and recovery](NEOFORGE-DEPLOY.md) for deployment. Test results
below describe the revisions and fixtures used in each run. For a new release,
[check the current pins and upstream changes](NEOFORGE.md#reviewing-an-upstream-merge).

The [full historical audit](https://github.com/PerennialWheat/hibernia-economy/blob/5e1c31421cb268052c74ff77ce18488a701919cd/NEOFORGE-AUDIT.md) retains the original baselines,
investigation notes, earlier measurements and test failures. In a local clone
run `git show 5e1c3142:NEOFORGE-AUDIT.md` to see the same record.

## Earlier verification

| Area | Regression coverage to retain |
| --- | --- |
| Permissions and interfaces | Check explicit denials for operators and ordinary players. Exercise command registration, private readers, cancellation and stale menus separately from the [Paper fixture inventory](NEOFORGE-PAPER-TESTS.md). |
| Settlement and recovery | Check resolved-account ordering, shared accounts, rollback before payment and manual review after an ambiguous commit. Keep the two-worker limit until the same contention and interruption cases pass at higher concurrency. |
| Containers and automation | Check both halves of double chests, controller replacement, relinking and movement during settlement. AE2 also lost command-installed cell contents in the standalone control. Use normal insertion and verify contents after restart. |
| Registry and chunks | Removing and restoring two physical listings took the active count from 400 to 398 and back. All 7,200 measured reload notifications arrived in the later profile. Compare forced reloads against an unregistered control before attributing stalls to shops. |
| Realty | Test occupied lease protection, offer preservation, permission changes, delayed schematic writes after same-name recreation, and WorldGuard ownership after rollback and restart. |
| Database and web | Test a clean installation and a matched backup restore separately. Run Explorer with dedicated Redis and MariaDB fixtures. See the [release checks](#8c5-and-8d-release-verification) for the MariaDB 11.7 rerun. |

### Sustained load with modded storage

The final run submitted 100 transfers/s for 330 seconds, crossing the
300-second recovery interval. It included eight chunk cycles, three
12-second database stops and the delayed upgraded barrel purchase.
Of 33,000 submissions, 27,762 succeeded, 5,236 completed exceptionally
and two returned unsuccessful results. The probe did not classify those
two further. All requests finished. The peak of 129 outstanding attempts
includes the submission that can be rejected at the 128-request limit.
Successful transfer latency was 51.76 ms at p95, 549.48 ms at p99 and
5,050.28 ms at maximum.

The ledger gained exactly 27,762 unique Elements transfers. Across the
modded runs all 43,802 Elements transfer keys were distinct, both sales
matched their journals, payments and tax, all postings balanced and no
materialized balance drift was found. The SQL trace recorded no server-thread
checkouts in the marked window. All eight histories again contained
50 entries in descending time order after shutdown.

## Batch 6B server-thread SQL and storage

Baseline `9e2e3b29`. Elements Vault `ada5015`, Economy `e436971`, Realty
`375f5e64`. No schema or version changes. The review follows connection factories,
MyBatis mappers and their entry points, command annotations, event handlers,
scheduler handoffs and file writers. A caller can invoke a synchronous public API
on any thread. Passing the sampled gameplay checks cannot rule out every such call.

### Source findings

| Area | Threading and outstanding exposure |
| --- | --- |
| Treasury and common | DataSourceProvider installs LocalTimeDataSource. Login recording and tax, command database handlers, search preparation and balance refreshes use workers. Help and syntax routes need no query. Shop commands delegate to the market writer. Triggered tax runs through an async command and scheduled cycles use HiberniaScheduler's scheduled executor. JdbcFeatureFlagReader uses a background refresh. Startup, migrations and administrative config reload remain lifecycle work. |
| Treasury public API | TreasuryApiImpl account, balance and ledger calls and the Vault compatibility adapter are synchronous. Their callers determine the thread. In particular, account redirects, collision checks and personal account resolution can involve distinct queries. The command and display caches cannot authorize payments. |
| Business | The command classes for accounts, firms, requests, roles, direct debits, staff, tax, chat, menus and sales use async database handlers, including shared aliases. Help and reload are separate. FirmSalesNotificationServiceImpl.record buffers on the event thread and flushes on a scheduler. FirmBalanceTaxListener runs on the tax cycle's posting thread. Direct service calls and externally posted events do not acquire their own worker. |
| Realty | SessionPool covers MariaDatabase sessions. RegionOps world registration, chunk sign reads, tag and sign writes, teleport sign lists, party resolution and purchase, rent and instalment operations use dbExec or ordered workers. RegistryIndex and migration reads run during backend setup. PropertyTaxService follows Treasury's tax thread. QueryService is separate from the game loop. Administrative backend reload can block. |
| Realty display risk | PartyNames.accountName uses a 60-second cache and calls TreasuryApi.getAccountById inline on a miss. A message or sign rendered on the game thread can hit SQL. Preserve the correct first label until the calling flows can preload it. No live coverage of cold account-backed region labels. |
| Elements default | The public balanceAsync path previously invoked balance on the server. It now uses an opt-in authoritative read. Transfer events remain on the server. Independent preview reads only populate display values. Stock, sale and recovery work remains ordered. Shop settlement still revalidates the account, player, items and capacity. |
| Optional Elements | With the overlap guard deliberately overridden, balance, balance-other and pay use the new capabilities. MoneyCommands.baltop still calls top. Administrative give, take, set and reset can synchronously mutate and reread balances. Auction menus, bids, collection, shop till funding and collection, shop removal, bank and exchange operations and third-party bridges can call synchronous backends. Item and internal digital balances need not involve SQL. Exposure depends on the chosen provider. |
| Compatibility | Vault supplies interfaces. Ordinary balance, withdrawal, deposit, checks, set, top and transfer retain their contracts. ApiFacade withdrawAsync, depositAsync and setAsync still schedule synchronous operations on the server. Transfer and balance retain the original path without provider opt-in. Command acceptance for a deferred payment precedes its final result. |
| Storage | Elements DataStore periodic and quick saves and TransactionLog already use workers. SqlBackend load, reload, switching and conversion can block the caller. The direct SQLite and MariaDB drivers bypass Hibernia tracing. Pre-conversion backups must finish before mutation. Free-sale journaling stays synchronous because it is the first durable record. Paid receipt files now queue before delivery acknowledgment. Realty snapshots immutable notices under the inbox lock and writes outside it. Reload and shutdown still flush synchronously. |

## Earlier findings and fixes

- **High, stale settlement.** Reproduced on two clients. After an Economy reload, an old menu
  sold a diamond for $10 from a former admin shop. The customer lost $10, the chest stayed at
  13 diamonds and the owner received nothing. Shop and row identity, ownership, mode, distance
  and quoted terms are now checked where applicable. Detached shops cannot overwrite storage.
- **High, inventory and money divergence.** The sell path paid before it knew whether the actual
  stacks fit. Filtering components can make items trade-equivalent without allowing stacking.
  The new path stages deposits, tracks inserted quantities by slot and reverses them on refusal.
  Buy failures restore stock through both shop and vault, dropping surplus at the shop as a
  last resort. Built-in payments wait for extraction. Quantities are checked before multiplying.
- **High, permission bypass.** Operator and default grants previously short-circuited explicit
  denials. Treasury, Business, Treasury API and Realty now distinguish an undefined node from
  a denial. Low-level non-player sources no longer get unconditional Realty access.
- **High, ledger isolation.** The Treasury handler inherited the catch-all currency predicate.
  Both quoted and total money must now be Treasury credits. Negative prices fail. Foreign
  prices stay out of Treasury discovery and receipts, and till controls remain available for
  internal settlement. The handler reuses the memo and logs post-transfer tax failures so a
  failed lookup cannot reverse the inventory side of an already committed transaction.
- **Medium, registry and integration gaps.** Economy reload now publishes a Vault event.
  Treasury reconciles current-session positions, handles moves, runs initial sync after shop
  loading and filters archived accounts and firms from search and suggestions. Realty exposes
  cancellable preflight on the NeoForge game bus. The Treasury ingest entry point is restored.

## Coverage matrix

This is the original parity review. Later release checks below supersede its route counts and open items.

| Subsystem | Evidence and status | Outstanding work |
| --- | --- | --- |
| Treasury and Treasury API | All 89 and 25 stock file/route pairs present. Nine additional Treasury routes for Elements integration. Tested permissions, ledger settlement, tax, discovery and error handling. | Paper integrations such as PlaceholderAPI and Plan require platform adapters. Tax status lists registered participants but cannot attribute arbitrary bus listeners to plugins. |
| Business | All 120 stock file/route pairs present. Tested permission denial and recovery, firm creation, deposit, withdrawal, overdraft refusal and payment. Shared database tests cover business rules. | The native firm chat path differs from CarbonChat. Full staff, debit and succession flows need multi-user replay. |
| Elements Economy | Reviewed fork changes against main, including trade, shop lifecycle, matching and management. Live container trades exercise both directions. Exact matches avoid component copies. Mismatches inspect the stack's components instead of the global registry. | Unobserved edits can wait for the configured recovery scan. Test modded inventories that prevent extraction after insertion. No cross-process transaction joins Minecraft storage and MariaDB. |
| Elements Vault | Reviewed the added shop API and event contract. The new reload event is additive and fired after storage and currencies reload. | Deploy both forks and Treasury together. A handler chosen by customer context may differ from the owner's till preview. |
| Realty | Compared Paper commands and events with the port and shared backend. Exercised creation, purchase, notifications, rent, deletion refusal and refund. | Native dialogs, other Paper event families, Vault group fallback, offline delivery, auction recovery, teleport hazards and modded schematic rendering need further coverage. |
| Realty Web | Shared upstream REST and Explorer. Exercised health, worlds, regions, search, stats, tags, activity, auctions, owner leaderboard, docs, OpenAPI and root over loopback. Purchase appeared in activity. | Docker-backed tests were skipped locally. Browser rendering, schematic bytes and custom resources were not replayed in this pass. |
| Docs | Checked build instructions, command declarations, role assumptions and test exclusions. | Stock wiki pages still describe Paper and legacy ChestShop. Follow the NeoForge guide for deployment. |
| Cross-cutting | Reviewed framework default permissions, scheduling boundaries, local build links and CI pins. No changes to generated Elements versions or stock checkouts. | Full Paper-only test exclusions, reload races and long-running scheduler behavior remain outside the verified scenarios. |

Route counts use unique Java filename and literal `@Route` pairs in each main source tree.
They do not prove command registration, authorization or message equivalence. Shop parity uses
Elements mechanics. The web directory and in-game search have different filters. Server shops
without positions cannot be represented by coordinate rows. Offline removals are reconciled by dimension UUID and
position after a complete registry load. Historical rows with unknown or different world UUIDs
are excluded. See [shop reloads](NEOFORGE.md#elements-accounts-and-shop-reloads).

## Integration contracts

- Register a Treasury `IngestApi` with `IngestProviders.register` at server startup and unregister
  on shutdown. The admin command resolves lowercase sources and invokes the first match on
  its async command executor. This port does not bundle a data importer.
- Listen for `io.github.md5sha256.realty.event.RegionActionEvent` on the NeoForge game bus.
  CREATE, REGISTER, DELETE, BUY, RENT, UNRENT and EXTEND run before command mutation. The
  event includes the region, actor and, for BUY, the paying party. Call `setCanceled(true)`
  to veto. Existing notification events remain post-commit.
- Listen for `ShopRegistryReloadedEvent` and re-read the Vault registry after an Economy reload.
  The full scan is limited to startup and reload. Stock sweeps update existing offers only.

## Repeating the live checks

Use a private copy of the world and configs, a new MariaDB schema and two connected clients.
Verify the configured database host and port for every mod before starting. The operator owns
a normal container shop. The customer is a non-operator in survival. The observed run used
NeoForge 21.1.268, Java 21, MariaDB 11.4.5, a 5% player-shop rate and 2% server rate.

1. Issue balance, business list and personal API key list as the customer. Deny
   `treasury.balance`, `business.list` and `treasuryapi.personal.list` through LuckPerms.
   All three calls were blocked and worked again after removing the denials. Explicitly
   denying `realty.command.info` blocked the operator too. The customer could not run
   admin ingest. The operator received a no-provider response for an unknown source.
2. Begin with $1,000 for the owner, $500 for the customer and 13 diamonds in the shop.
   Buy one at $10 and sell one at $5. Chest counts were 13, 12, 13. Final balances were
   $1,004.50 and $494.75. Admin mode kept the chest and owner balance unchanged and
   deducted $0.10 tax on the $5 sale.
3. For the stale quote regression, leave the customer on the admin purchase confirmation.
   Reload Economy and switch the shop back to normal as the operator. Accept the old offer.
   The customer was prompted to review it. Neither balance, inventory nor sale count changed.
4. For the partial insert regression, exclude `minecraft:repair_cost` from matching and use
   two diamonds per bundle. Fill 26 chest slots with stone and put 62 plain diamonds in the
   last slot. Sell a plain diamond and one with repair cost 1 together. Both were returned
   intact, the chest stayed at 62 and no payment or sale was recorded. Replacing the second
   item with a plain diamond succeeded. Chest stock reached 64 and the customer netted $4.75.
5. Remove one linked server shop from the isolated JSON store. Reload Economy, restore the
   entry and reload again. Its active flag went from 1 to 0 to 1. Both player-shop rows
   remained active.
6. Grant the customer Realty buy, rent, unrent and info. A $45 freehold purchase moved $45
   between accounts, updated the holder and notified the seller. A $5 lease blocked ordinary
   deletion while occupied and returned $5 on immediate unrent.
7. In a temporary test mod, register a game-bus listener that calls `event.setCanceled(true)`
   when `event.region().id().equalsIgnoreCase("veto" + event.action())`. Creation of
   `vetocreate` was blocked. Creating `vetobuy` succeeded but buying it was blocked. The
   listener ran on the server thread and balances and region count confirmed the vetoes.
8. With the final release jars, mark all three disposable listings inactive before startup.
   All three became active on boot. A two-item purchase and sale returned the chest to 64
   diamonds. Temporarily archiving the owner removed only that shop from the customer's
   diamond search. Restoring the account restored eligibility.
9. Open a firm, deposit $50, withdraw $10, attempt a $100 overdraft and pay the other
   player $20. The overdraft was rejected. The firm retained $20 and the recipient's
   balance increased by $20.

Stop the isolated server before removing its database and world. The test listener is not a
release dependency.

### Repeating Explorer checks

Use a disposable loopback MariaDB with database creation privileges. Test setup
drops tables. In `economy-explorer`, set `DB_HOST`, `DB_PORT`, `DB_USERNAME`,
`DB_PASSWORD` and a `DB_NAME` containing `test`. For the complete Vitest run
set `RUN_INTEGRATION=1`, `RUN_ROLLUP_SCALE=1`, and `RATE_LIMIT_TEST_REDIS_URL`
to a disposable Redis instance. Run `npm test -- --maxWorkers=4`. Run
`npm run test:e2e -- --workers=2` for the browser suite.

For the four real API cases, run Treasury REST on loopback with the same disposable
database, `WEBHOOK_ENABLED=false` and a fresh test-only `JWT_SECRET`. Set
`TREASURY_API_BASE_URL` to the local origin (for example `http://127.0.0.1:33106`)
and `E2E_REST_JWT_SECRET` to that same disposable secret in the test shell. Unset
`E2E_BASE_URL` and `TREASURY_ADMIN_TOKEN`. Run
`npm run test:e2e -- --config=playwright.rest.config.ts`. This profile uses
signed sessions, seeds its own SERVICE key after reset, and keeps the role shim
off. Destroy the test database and discard the test secret after the run.

## Realty and Framework merge audit

Compared the pinned forks at economy `9ad4b548` with upstream Realty `56098ab5`
and Framework `bfdfb117`. Both upstream tips were ancestors. Realty merge `948b1001`
preserved the settings change from `6964d834` with the same stable patch ID against
the incoming parent. Framework had no post-fork merge to resolve. Economy merge
`053008cb` retained both histories. The discrepancies below were in the adapters.

| Priority | Area | Correction and evidence |
| --- | --- | --- |
| High | Realty authority | Check the invited agent's conflict exemption. A firm manager received zero invitations with only the inviter exempt and one with only the invitee exempt. The authority itself remained ineligible in both cases. |
| High | Region access | Removed the broad `realty.admin` shortcut. Match Paper's direct and inherited ownership rules, title and tenancy precedence, transfer routing and administrative redefine gate. Tests compare command defaults to Paper's descriptor. Live explicit denial blocked operator redefine. |
| High | Sign placement | Query WorldGuard build access at the physical sign independently of the advertised region. A non-operator with the landlord bypass was refused in a protected area, then succeeded after gaining membership there. One sign was recorded. |
| Medium | Framework upgrades | Restore additive config and message reconciliation before loading. Include bundled contents in the version marker because NeoForge releases can reuse a version. Live startup restored a deleted setting and message, retaining a custom key, comment, custom message and tax overrides. |

Verified Realty `4b08b851` and Framework `35ca975` with Java 21. The economy build
and release passed with a disposable MariaDB 10.11 instance at +05:30. Test reports
showed 97 Framework, 876 Realty backend, 6 NeoForge adapter, 345 Realty REST and
274 Realty frontend tests passing. Run the economy and Realty builds sequentially
on Windows because the composite builds share output jars.

Live checks used a disposable NeoForge 21.1.268 world and two temporary protocol
clients. Both Fabric bridges had empty saved server lists. The checks cover server
behavior, not graphical rendering. Paper-only dialog, menu and integration fixtures
remain outside the NeoForge suites. The Framework command annotation permits
method overrides and upstream has the same visibility and execution split.
No change was made to that contract.

## Pre-8D economy merge

Integrated the 72 upstream commits in `6b7e02ae..e1ec7bfc` into the NeoForge
line starting at `40ed3783`. The other repositories and submodule pins are unchanged.

- Treasury uses NeoForge senders and the framework scheduler for the new
  admin confirmations, audited transfers and external ledger notifications.
  The default limit on balance tax proration is four weeks. Explicit zero
  still means unlimited. Business uses the existing main-thread permission
  adapter for the staff sync override and the new firm lifecycle rules.
- Preserved the upstream key checks, REST enforcement, Wrapped page and seed,
  Explorer configuration, CI and operator guidance. The Paper ChestShop
  resolution changes remain in the excluded source tree. Elements still handles shops.
- Applied 73 existing migrations up to V75, then the five unchanged incoming
  scripts as V76–V80. The upgraded and empty-start MariaDB 11.7 databases
  matched on 78 version, script and checksum tuples and column definitions.
  Explorer checks V79 for firm role management. See [mapping](NEOFORGE.md#flyway-migration-numbering).
- The final serial Gradle build, framework tests and release task passed
  with CI database settings (MariaDB 10.11). Reports including up-to-date
  tasks total 2,825 tests across nine modules, with zero failures or skips.
  The serial run regenerated all 607 REST results after overlapping builds
  interfered with the Gradle report files.
- Explorer passed type checking, lint, 2,686 regular and integration cases and
  four separate scale cases (four days at 35,000 transactions per day).
  Wrapped passed 227 cases, deployment tooling 24, workflow and release
  scripts 15 and migration checks 46. The workflow tests normalize CRLF input.
- A disposable NeoForge 21.1.268 server ran V80 with both Fabric clients.
  The ordinary player could not run admin set or staff disband. The operator
  previewed and confirmed a set from $10,000 to $12,000 and a reset to $10,000.
  Missing, mismatched and replayed confirmations were rejected. A daily tax
  trigger fired once. Both owner-confirmed and operator disbands succeeded.
  Enabling announcements initialized the cursor at transaction 4. A synthetic
  balanced REST ledger entry advanced it to 5 and delivered one $12.34 message
  to client2. Its sender label was the personal account UUID. This exercised
  the consumer through SQL, without an HTTP request. The traced gameplay
  window had zero server-thread checkouts. No existing server was deployed to.

### MariaDB concurrency follow-up

On MariaDB 11.7.2 with the default `innodb_snapshot_isolation=ON`, seven
Treasury and two REST cases reported stale records during transfers, name
claims, fine revocation, daily limits and account archival. Recompiled
Treasury and REST from `40ed3783` in a temporary directory and reran the
same unchanged tests with V75. All nine reproduced there. On the merged
code all nine passed in the disposable 11.7 instance with the setting off.
No production setting or transaction isolation policy was changed. Track
this separately from Business, which already uses READ COMMITTED.

## 8C.5 and 8D release verification

The changes at `440afba3` retain Hibernia's locking-read behavior on MariaDB
11.6.2 and later. The shared pool configures the session with the existing
time-zone statement. Personal API debits whose label is the owner's UUID
use the current name in the same query. Missing names use the API fallback.
Named accounts and government labels keep their display names.

- The focused suite passed 179 Treasury and 11 REST cases on each of MariaDB
  10.11.20 and 11.7.2. This includes the nine previous failures. Gradle
  reused results when changing JDBC variables, so the 10.11 run used JUnit
  directly against the compiled classes. The 11.7 global flag remained on.
- The economy build reported 2,827 tests without failures or skips, including
  up-to-date modules. Business, Treasury, TreasuryAPI and REST were forced
  to rerun on 11.7. Explorer passed 2,686 tests, four separate scale cases,
  type checking and lint. Deployment tooling passed 24 tests and the combined
  Node checks passed 290. Reran Wrapped and the identity repair tests with
  database fixtures enabled (251 passed, zero skipped, overlapping the
  combined run). Both Elements checks passed. Economy reused eight
  test results and Vault had no standalone test sources.
- Realty reported 878 backend, 49 NeoForge, 345 REST and 274 frontend tests
  passing. Its composite build initially failed to save Gradle's configuration
  cache. The economy version generator now captures two plain strings in the
  task registration. Verified cache storage and reuse with the normal wrapper.
- Started with an empty database, fresh world and config templates. All 78
  migrations through V80 applied. Created GovSecurity from the console and
  reloaded Realty to resolve its default parties. A synthetic REST transaction
  delivered a single $12.34 notice naming client1 to client2. This exercised
  the ledger consumer directly. The clients paid in opposite directions.
- A cold test chunk initially prevented placement of the test platform.
  Loaded it, verified the platform and respawned the second client before
  trading. A $10 payment overlapped a $10 diamond purchase. Resale paid $5.
  A full inventory and an excessive payment were refused. Firm disband
  required a preview. Client2 bought a $20 freehold and could not delete it.
- Stopped the server and restored the database dump into another MariaDB
  instance and the file snapshot into a separate directory. Both players
  rejoined. The balances were $9,972.66 and $10,007.34, GovSecurity had $20,
  the shop held four diamonds at $10/$5 and client2 still owned the plot.
  Nine transactions, two sales and zero interrupted deliveries survived.
  A non-operator could not toggle admin mode. An operator enabled it, the
  next $10 purchase credited the system account and the physical stock
  stayed at four. All ten transactions balanced. No traced server-thread
  checkouts occurred in the tested windows.

The [deployment guide](NEOFORGE-DEPLOY.md) covers installation, acceptance
and recovery. Live tests used private loopback servers and two Fabric clients.
No production data, external webhooks or public deployment were used.

## Post-8D player screens

Framework `5a8ee55` supplies locked inventory screens, text input and a virtual lectern.
Realty `6da08f92` shares the search mapper and subregion validation with command users.
The old named subregion route omitted Paper's extension cap. Both routes now use
`ExtensionCap`. A missing numeric grant permits zero renewals unless unlimited is granted.
No changes to the tax scheduler, Elements, migrations or upstream Paper sources.

- Targeted Gradle results from the JUnit XML files were 131 Treasury Wrapped and tax cycle
  tests, 30 Business balance tax tests, 98 Framework tests and 52 Realty NeoForge tests.
  All passed with zero skips in those suites. The Paper-only menu tests remain excluded.
- On isolated NeoForge 21.1.268 with MariaDB 11.7 and two Fabric 1.21.1 clients, verified
  weekly Business and daily Realty reporting, the empty firm screen, distinct private
  recaps and explicit chat page 2. MCP screenshots confirmed the correct first page
  for each player. The bridge cannot drive lectern buttons. The server menu test
  covered page bounds, next, jump and Take Book. No virtual items remained in inventories.
- The non-operator bought the freehold and selected corners with the wand. Denied creation
  after permission removal, rejected nonfinite rent, verified rent, duration and extensions.
  After the cap fix, rejected an over-limit command and removed a two-extension grant at
  review. The lease count stayed at one. Retrying with zero extensions and two rapid clicks
  added one residential lease at 14 per 30 days. A second player found it by tag. Concurrent
  maximum and minimum filters at 20 returned the 14 and 25.50 leases respectively.
- The SQL trace checker reported no server-thread checkouts in three measured windows.
  This was targeted verification, not a full release or modpack regression. Multiple eligible
  parents, multi-page live results and polygon preview rendering remain unverified live.
  English menu labels, vanilla lectern controls and chat fallback for oversized recaps
  are presentation differences. Rebuild the matching economy and Realty jars together.

## 9A parity and player interfaces

Two Fabric 1.21.1 clients used a temporary loopback NeoForge 21.1.268 server with MariaDB 11.7,
WorldGuard, WorldEdit and LuckPerms. Client1 was an operator. Client2 held the specific wand
and creation grants, bought both nested freeholds and chose the larger parent. The private
polygon preview was visible from outside. WorldGuard reported a poly2d child under outer
with bounds (-2, -61, -2) to (2, -58, 2). Search navigated forward and back across 12 results.
After creation and restart, 13 results occupied two pages and the final three were centered.

- Both clients opened the Meridian firm overview. The owner used the chooser and staff screen,
  the non-owner viewed the public account list. Both clients opened their own Wrapped readers.
  Existing menu commands now take one permission snapshot for loading the overview and
  check access before rendering. Paper-specific exclusions remain in [the fixture review](NEOFORGE-PAPER-TESTS.md).
- Checked /find main, filters, both sort pages, results and preview. Both stock click actions
  initially produced unknown commands without a compass mod. Retest returned the correct
  coordinates and the diamond preview, including Back. Configured alternatives remain player commands.
- Checked player-shop owner, pricing, trade and confirmation screens, server-shop editor,
  pricing and trade, auction sell, browse, listings, collection, bid and confirmation. Two
  purchases across restarts reduced stock 32 to 30. MariaDB recorded two sales totalling 6.
- Before the fix, 15 traced server-thread database checkouts originated in auction balance
  hints (nine browse, six bid). The repeat window with auction menus, six rapid bid increases,
  cancelled confirmation, /find, Realty paging and a player shop purchase had zero. Bid 5.06
  and balance 9697 remained distinct. A separate confirmed 5.00 bid notified both players and
  produced 13 checkouts at AhTrade.bid. The preview change leaves settlement synchronous.
- Targeted JUnit XML totals were 79 Treasury, 63 Business, 6 TreasuryAPI, 99 Framework,
  52 Realty NeoForge and 9 Elements Economy, with zero failures or skips. Includes Gradle
  reuse. Only the 1.21.1 target was built. The version-neutral Elements source was updated
  in parallel. No production rollout, long soak or complete modpack validation in 9A.

## 9A.5 Financial auditability

Treasury owns wallet commands even with the guard disabled and `treasury_commands`
forced on. Shared roots with distinct subcommands are preserved. CI pins Elements Vault
41acbc8 and Elements Economy 3c56fb3. The optional escrow interface leaves providers
without it on the normal Elements path. Treasury uses its ordered financial worker,
captures the transaction ID inside settlement and resolves lost replies using the existing
deduplication lookup. Ordinary API calls receive distinct keys per invocation. Only an
operation carrying a stable key can be safely identified across attempts.

### Evidence

- The local test database had 103 transactions and 206 postings. No unbalanced transaction,
  orphan posting or materialized balance difference was found. All 22 paid retained sales
  matched amounts. Four free trades had no transaction. The $119 system balance was net
  ChestShop activity. Elements funding and collection #38 and #39 netted to zero. No
  outstanding JSON till was observed. Listings and collect files were absent.
- Four older payments #9, #11, #13 and #14 ($12, $6, $8 and $4 gross) had no sale rows.
  Posted ChestShop tax was $9.89 versus $8.79 on retained sales. Taxes #10, #12 and #15
  account for the $1.10 difference. The cause of the missing rows is unknown. No historical
  data was changed. This was a read-only local observation, not a production certification.
- Isolated NeoForge 21.1.268, MariaDB 11.7 and both Fabric MCP clients. Treasury handled
  balance, a $1.23 payment and leaderboard. The non-operator could not use eco give.
  $5 and $6 bids, prior bid return, staff removal, refund collection, repeat collection,
  $12 buy under row lock and $15,000 insufficient bid were exercised. The lock prevented
  concurrent collection while chat remained responsive. Both marked SQL windows passed
  check-server-sql.mjs. Transaction IDs and messages appeared in /transactions. Explorer
  AccountTransactions renders the message and memo by source inspection only.
- Stopping during a locked $3 bid produced committed transaction #10 with no listing
  update. Restart refused collection for both players. The audit flagged exactly $3 and
  the pending operation. After matching the posting, the isolated listing and receipt
  were manually restored and expiry advanced. Three diamonds were verified on the winner.
  The seller collected $2.85 via the GUI once (#11), leaving $0.15 at 5% and zero
  unexplained auction difference. No automatic replay. Disposable data only.
- 24 targeted Treasury tests and 11 Elements Economy tests passed, including replay of
  one escrow key, lost transfer reply, failed load and save ordering. Treasury release and
  Elements jarJar/check passed on 1.21.1. Other game versions were not built.

### Boundaries

One financial auction mutation runs at a time. Conflicting actions ask the player to retry.
The checkpoints copy dirty auction collections and serialize writes on the existing saver.
This is a conservative throughput tradeoff. The journal covers Treasury auction payments
and box changes, not every inventory mutation. Minecraft inventory saves, the journal,
Elements storage and MariaDB cannot commit as one unit. A hard power loss, pre-existing
missing files, manual editing or restoring unmatched backups can still require investigation.
The shared system account is not segregated escrow. Operator review remains necessary for
other plugins, tax exemptions and unresolved delivery. No deployment or replacement of
the prior release archive was performed.

## 9B regression and recovery

The disposable environment used Java 21, NeoForge 21.1.268, Hibernia 6041f8a2,
local dependencies, MariaDB, WorldGuard, LuckPerms and Vanishmod 1.1.21. The
initial build needed a trailing comma in the NeoForge convention plugin to pass
Spotless. The full build, framework tests and release task then passed. The live
auction regression started with Elements Economy d8b45b9 and finished with
the direct-delivery fix in 9bff403. No production deployment.

| Check | Evidence |
| --- | --- |
| JVM | 2,862 Hibernia tests, 99 framework tests and 14 Elements Economy tests. Vault built without test sources. Realty reruns passed 52 port, 878 backend and 345 REST tests. The prior party race did not recur. |
| Web | Realty Web passed 274 frontend tests. Explorer passed 2,685 tests with Redis and MariaDB, then all four opt-in rollup cases separately at full scale (1,050,000 synthetic transactions). 41 Playwright cases covered transaction layouts and authentication across desktop and mobile. |
| Visibility | Both MCP clients joined. With client1 hidden using Vanishmod, client2 saw its own rank become 1 even with the hidden account leading. Console retained both accounts. |
| Gameplay | The ordinary player bought a freehold and could not delete it. Checked insufficient funds, full inventory refusal and both directions of a bread shop ($10 buy, $5 sell, $0.75 tax). Five minutes of 150 opposing payment pairs at $0.10 per transfer also included balance and leaderboard reads. No traced server-thread SQL checkout in the marked interval. Two 100-tick samples averaged 1.3 and 1.2 ms, with p99 of 11.2 and 1.8 ms. |
| Backup | Stopped the server, dumped MariaDB and restored the world, player files, config, store and journal together. Verified 324 file hashes before changing connection ports. The second instance matched 310 transactions, 620 postings, $0.75 tax, $3 bid and $12 proceeds. Both clients checked balances, property and shop state after restore. |

### Interrupted collection

Held the recipient balance row locked and terminated the isolated JVM during a
$12 collection. Both players were blocked from auctions after restart. After
releasing the lock, verified no active transaction, no posting for the operation,
unchanged balance and byte-identical listings, boxes and receipts. Recorded the
review and archived the marker while stopped. A fresh collection paid once
(transaction 312), and a second request paid nothing. Advanced the isolated
listing deadline to settle the three-diamond lot and verified the winner's items.
An ambiguous commit still requires operator review.

### Direct buy regression

Seed 100 single-item fixed-price lots at $1 each in a stopped disposable store.
Use the second client to buy and confirm each lot, waiting for its receipt before
the next click. Check the inventory count without clearing it. Terminate the test
JVM before another player save, then rejoin and compare items, receipts, seller
proceeds and ledger postings. Keep the test items distinct across runs.

The first run exposed a stale row on the sixth attempt, with no duplicate debit.
The menu now refreshes after settlement if still open. After completing 100 buys,
the buyer held 100 stones but only 66 survived the forced exit. The financial
audit alone did not detect this. Treasury buy-now delivery now saves only the
recipient through Minecraft before closing the receipt. If the save event is
missing, the pending operation blocks further auctions. Undelivered remainders
go to the collection box. The synchronous player save adds disk work on the
server thread. It does not issue financial SQL.

The repeat used 100 cobblestone purchases in 29.012 seconds including client
waits. All 100 survived the forced exit. A 100-tick sample during the run averaged
1.9 ms with p95 2.4 ms and p99 5.1 ms. The end sample averaged 1.4 ms with p99
13.0 ms. No traced server-thread SQL checkout. The seller collected $203 once
(two $100 runs and the $3 winning bid). The 205 distinct receipts included 201
buys, two collections, one bid and one finish. The stopped audit found 512
transactions, 1,024 postings netting to zero, $0.75 tax matching sales, no
remaining bids, boxes or tills and zero unexplained auction balance. The initial
34 lost test stones belonged only to the discarded reproduction.

A NeoForge save notification cannot establish physical durability. This test
does not cover host power loss, every storage failure, listing creation, item
withdrawal or subsequent transfers between inventories. No final modpack run.

### Historical local sample

Read-only inspection found no corresponding sales for shop transactions 9, 11,
13 and 14. Tax transactions 10 ($0.60), 12 ($0.30) and 15 ($0.20) account for
the difference between $9.89 posted and $8.79 reported. The government sale
at 13 had no matching tax. No rows were backfilled. Repeat against the actual
deployment backup before drawing conclusions about that environment.

## Auction inventory follow-up

Elements Economy f50f803 adds a shared pending marker for item moves and
financial operations. Item-only completions go to `inventory.jsonl`. A take-all
saves the player and updates the box once for all stacks moved. The file
worker handles journal writes. Minecraft saves the individual player on the
server thread. The 1.21.1 build passed all 18 tests, including four new journal
tests covering failed saves, blocked replay, failed receipts, no-op saves
and multi-stack completion. The common implementation mirrors the change.

Two Fabric MCP clients used a disposable restore of the 9B snapshot.

- Listed 17 lapis and 13 amethyst shards. After an abrupt JVM exit both listings
  remained active and the stacks were absent from the sellers' inventories.
- Cancelled both, withdrew lapis through the single-item GUI and collected the
  shards with $12 via command. After another abrupt exit both stacks were
  present once and repeat collection returned nothing.
- Held the inventory receipt file exclusively while listing the lapis again.
  The pending record survived. Both clients remained blocked before and after
  a forced restart. Verified exactly one matching listing and no lapis on the
  seller, then recorded the review and archived the marker while stopped.
  No item or payment was replayed.
- With the final build, the other client bought the lapis for $68. A full
  inventory left four emeralds in the box while the proceeds paid once.
  After freeing space, GUI take-all returned the emeralds and 22 redstone in
  one save. Both clients retained the expected counts after another abrupt
  exit and neither could collect again.
- The new $10 bread buy and $5 sale produced $0.50 and $0.25 in both the
  sales report and tax postings. The stopped database showed $1.50 on each
  side including the restored trades, 317 transactions, 634 postings netting
  to zero, $3 still held for one active bid and zero unexplained escrow.
  No traced server-thread SQL checkout during the marked gameplay windows.
  No historical repair or tax calculation change was needed.

These checks cover process termination and a failed receipt append. Separate
player, world, journal and database writes still cannot guarantee atomicity
under hardware failure. Preserve ambiguous evidence for operator review.

## 10A and 10B — Core economy and physical shops

The two Fabric MCP clients used a disposable NeoForge 21.1.268 restore with
MariaDB 10.11. No changes to auction behavior, tax rates or financial concurrency.

### Search and payment results

Five pairs of simultaneous `/find bread` searches opened the sell results for
roughly 400 shops with one paying account. Timings include MCP polling and menu
delivery. The sample is a local comparison of repeated-owner searches.

| Measure | Before | With batched reads |
| --- | ---: | ---: |
| Median click to results | 1,223.5 ms | 146.5 ms |
| Range | 1,100–1,236 ms | 134–299 ms |
| Account and balance SELECTs over ten searches | ~8,000 | 20 |

MariaDB statement digest deltas include background activity. Search now resolves
eligible payers in batches of up to 512 distinct IDs. Results are local to each
request. No price, balance or permission cache survives the search. Invalid
fallbacks stay unavailable. The final review also switched the configured
server payer preview to read-only resolution and shared the settlement check
for blocked government accounts. Settlement still checks actual balances.

Loaded a further 128 shops and paged through 529 bread offers (11 full pages
and 34 on the last page). A normal customer bought and sold bread. Both
clients as non-operators confirmed the last loaf at a government-owned shop.
One $10 sale and $0.50 tax posted, the other request was refused and the
registry reached zero. A hopper added four items to a 27-offer barrel and
extraction remained blocked. An independent console slot replacement bypassed
the event path and converged on recovery. Retain the five-minute fallback.

A rapid command run hit vanilla spam protection. Reconnected and reduced
the rate to one command per client every two seconds. The mixed run completed
98 distinct payments between players and to government with 12 additional
searches while the remote shop chunk was unloaded and restored. The stopped
audit counted 497 transactions, 994 postings netting to zero and $2.00 tax
matching sales. No traced main-thread SQL checkout in the marked windows.
The active run used two transfer workers and the existing admission limits.
The load rate measures gameplay behavior, not maximum transfer throughput.

A 115-second JFR recording captured eight GC pauses, the longest 36 ms.
The final 100-tick sample averaged 1.7 ms (p95 2.3, p99 2.5 ms). A sample
during forced chunk restoration reached p99 84.3 ms. Samples include world
and lighting work. They do not establish that the registry caused the spike.
The recovery loop previously lacked an elapsed-time check. It now yields
after the shared 2 ms target or 32 entries, allowing one for progress.
Outstanding keys drain before rotation. A single slow handler can overrun.
The simulated 2,000-shop test covers an overrun beyond the target interval.

### Final build verification

The targeted Gradle run passed 292 Treasury tests, including the ledger, account
services, worker contention, outage handling, query batching and schedule tests.
Elements Economy passed 18 tests on the 1.21.1 target. On a fresh disposable
restore, both clients created and funded separate firms with $100 each. After
an opposing $1 payment pair, they submitted 30 more payments in pairs to each
other's firm, the other player and government. All 30 had distinct ledger
messages and both firms finished at $98 as expected. Both clients found the
firm-owned shop under TenWorks in sell results. The final audit counted 344
transactions and 688 postings netting to zero. No traced main-thread checkout.
These counts describe a separate restore from the 529-shop test.

### Physical inventory comparison

A separate server run used real Create 6.0.10, AE2 19.2.20 and Sophisticated
Storage 1.6.32.2295. A temporary probe compared the previous independent
handler lookups against one resolution per synchronous stock read. Each
case had 27 offers. After 101 warmup ticks, 51 paired samples alternated
execution order. The table gives median microseconds and allocated bytes on
the server thread for counts and capacity only. It excludes SQL and menu work.
The probe was injected into the disposable server copy only.

| Container | Before µs | After µs | Before bytes | After bytes |
| --- | ---: | ---: | ---: | ---: |
| Barrel | 65.8 | 52.6 | 84,352 | 81,808 |
| AE2 sky stone chest | 32.9 | 24.3 | 4,752 | 3,056 |
| Sophisticated netherite barrel | 131.7 | 118.0 | 8,208 | 6,512 |
| Create vault | 41.9 | 34.8 | 62,320 | 60,624 |
| Double chest | 97.2 | 82.0 | 169,888 | 163,528 |
| Barrel with linked Create vault | 181.8 | 80.2 | 991,984 | 160,944 |

The initial Create fixture required explicit single-block dimensions. The
table uses the stable restart. All paired stock and capacity checksums agreed.
Each hopper delivered five bread, plus six through the linked vault. The
registry retained 11 for that shop after restock and restart. Handler references
are never cached across reads, chunk unloads or transactions. The common tree
uses its version-neutral slot API. No final modpack run.

## 10C — Business and Realty

An isolated 1.21.1 server used two Fabric clients, a restored MariaDB 10.11
database, 2,001 registered WorldGuard cuboids and 2,000 future leases. Client1
owned the firm. Client2 was one of 2,001 employees, including 2,000 synthetic
UUIDs. SQL numbers below are statement digest counts, not end-to-end timings.

| Scenario | Before | After |
| --- | --- | --- |
| Owner and employee each send one message | 4,002 employee rows returned, 12,016 examined | 2 returned, 2 examined via `uq_emp_one_current` |
| Manual sync of 2,000 plots sharing a government title and grant | 6,001 account, 4,000 member and 4,000 authorizer selects | 2 account, 1 member and 1 authorizer selects |
| Startup flag refresh | Full region YAML save per plot. Server thread sampled in `RegionManager.save` and the 60 s watchdog fired | One joined state read for 2,001 properties with static profiles, one save per changed world. Cleared 2,001 stale priorities and flag sets |

Both players saw both firm messages. Removing the employee in SQL while
chat remained selected stopped both receipt and sending on the next messages.
Rejoining restored access. The owner deposited $12 and paid client2 $3, leaving
$9. Client2's balance increased from $9,881.75 to $9,884.75. Employee withdrawal
was denied. A Manager grant added client2 to one plot, then removed them after
demotion on the next sync. Both passes changed exactly one region.

The sweep cleared one deliberately expired tenancy, leaving 1,999 active.
With none due, the two lease scans each examined 2,000 rows and averaged
under 1 ms each over four samples at a 200-tick interval. Separate endDate
and terminationEffectiveDate indexes reduced isolated no-match predicate
scans to zero rows on a temporary copy. No schema fork or interval change
was justified at this scale. The server captured a 125-block schematic
(43 bytes) while the owner inspected the plot. Capture already uses a block
budget and deferred ticks. This was a small functional check.

On restart a static SOLD profile persisted priority 4 and a greeting on all
2,001 plots. Reload left the YAML timestamp unchanged. The final 100 ticks
averaged 1.9 ms, p95 2.7 ms and p99 6.6 ms. This short window excludes startup.
Both clients exchanged messages again and the firm retained $9.
The traced SQL check passed for restart, chat, reload and unchanged syncs.
It failed in the separate role-change run with two server-thread checkouts,
both in RealtyBackendImpl.recordAccessMembers. Those writes bracket WorldGuard
changes to avoid losing track of grants. Moving them needs coordination with
ownership changes and manual grants. Searches and dynamic profiles still
load details per region. No mass grant rewrite or large schematic benchmark.

Gradle passed 930 Business, 878 Realty backend and 55 Realty NeoForge tests.
The first Business run hit a test database reset lock timeout. The full rerun
passed. Rebuilding Realty separately cleared a Windows shared JAR lock.
Realty revision `c59f487d`. No deployment.

## 10D — Explorer and Realty Web

Two Fabric clients on an isolated NeoForge 1.21.1 server paid each other $2.50
and $1.25. Final balances were $10,001.25 and $9,883.00. Ledger IDs 311 and
312 and both payment messages matched the client actions. Chromium displayed
both messages in a copy of the database using Explorer's local test viewer.
No traced server-thread SQL checkouts occurred in the marked gameplay window.

| Check | Result |
| --- | --- |
| Transaction feed | Two first-page loads on a separate 1,050,010-transaction database displayed 50 rows each. The transaction select averaged 1.37 ms, the postings select 7.17 ms. These are MariaDB digest timings, excluding HTTP and rendering. |
| Shop directory | 20,001 entries including 20,000 synthetic rows. The initial count cost 32 ms and first page 35 ms in one cold sample. After the change, pages 1, 2, 100000 and 801 used one count and three row queries. Both final requests showed the same last shop. |
| Realty map | 54 successful API requests, 2,501 geometry rows and no missing outlines. Chromium used the rebuilt frontend against live REST and QueryService. Searching for tenplot2500 showed its sale price. |
| Map rendering | A deterministic test with 26 geometry pages, 26 freehold pages and one lease page produced 14 snapshots including completion, down from 54 per the previous algorithm. HTTP concurrency and the 200-page ceiling are unchanged. Snapshot counts are not frame timings. |

The count key includes filters and excludes sort and pagination. The directory
still checks linked access before shared reads. Searches bypass shared caches.
Rows and counts have separate one-minute cache windows and a 60-second stale
age limit. They can disagree briefly during concurrent edits. The account
and export rate limits retain their existing budgets and Redis behavior.
Geometry returned public max-age=60. No new public throttling was introduced.
Cold directory sorts still scan the registry. Realty repeats a search count
per page (about 8 ms per statement in the map sample). Sharing those counts
would require a freshness policy for changing contracts and filters.

Economy Explorer passed 2,687 tests with disposable MariaDB and Redis, then
four separate scale cases including concurrent writes and indexed reads.
The scale run took 279.66 seconds. Type checking and linting the changed
files passed. Realty Web built successfully. All 277 frontend tests passed on
the pinned Node 22.18.0. Two resource-pack Blob tests had failed under local
Node 24. Realty revision `5a7d77d6`. No deployment or schema change.

## 10E — Maintenance automation

The packaging trial used economy a534b1e19a51, its pinned submodules and
both pinned Elements checkouts. The six verified archive JARs booted with
the test server's existing dependencies. Two MCPFabric clients checked
Treasury balances, Business help, a known Realty plot and simultaneous $1
payments in each direction. The repeat used direct MCPFabric discovery after
restart. Each of the four transactions (311–314 in the disposable database)
had two postings summing to zero. Both balances returned to their original
values and both marked windows passed the server-thread SQL guard.

| 100-tick sample | Mean | p95 | p99 |
| --- | ---: | ---: | ---: |
| Initial run | 1.2 ms | 1.5 ms | 1.6 ms |
| After restart | 2.2 ms | 2.9 ms | 6.7 ms |

The second report measured +5.1 ms p99. Replaying the same log against a
1 ms ceiling failed as expected. Startup proximity differed. Use these runs
to validate the reporting mechanism, not as production capacity estimates.

At the cached upstream merge base the scan found 513 command, route and
permission literals, zero removed and 25 added. The three config scans
reported no missing or changed simple settings. ChestShop.find is declared
default true in the legacy descriptor and carried by Treasury for /find.
Seven additional Business debit default strings have no matching command
permission annotation. The port retains the upstream finance and pay checks.
No permissions changed in this batch. Five cached upstream refs had no pending
commits. A temporary Git test detected a Paper import and permission in a
shared-looking file. No live fetch, merge, publication or deployment.
