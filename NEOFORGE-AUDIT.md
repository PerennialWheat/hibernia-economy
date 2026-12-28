# NeoForge 1.21.1 feature audit

The comparison uses stock Economy `d62c4db0`, Realty `56098ab5`, framework `bfdfb11`,
Elements Economy `7c50c74` and Elements Vault `2f50634`. The port started this pass at
`4558315a`, `9f84d231`, `bb7b79c`, `c07decd` and `b6d69b7` respectively. See
[build and upstream review](NEOFORGE.md) for local dependency resolution and merge checks.
The scope is the NeoForge target. Paper source retained for merging does not establish runtime
support. No legacy shop migration is needed or performed.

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

## Batch 8C upstream parity and reload performance

Checked economy `1b143fab`, Realty `b799809a` then `8da7608f`, Framework
`35ca975`, Elements Economy `76c21c0` and Vault `155e9fc`. Each fetched
upstream main was an ancestor of the tested branch. The respective upstream
tips were `6b7e02ae`, `56098ab5`, `bfdfb11`, `7c50c74` and `2f50634`.

### Parity checks

- Compared single-line command annotations by source path, kind and normalized
  argument in Treasury, Treasury API and Business. The fork retained all 27
  command declarations, 236 routes, 175 permissions, 446 arguments and 30
  greedy arguments counted upstream. This checks declarations, not every
  runtime permission combination. Legacy ChestShop remains excluded.
- Compared Git blob IDs by migration suffix. All 72 upstream economy SQL
  migrations matched despite renumbering. The three extra scripts cover
  multi-offer shops, server accounts and market delivery.
- Reviewed the latest main changes, Framework route visibility, Explorer
  shop filters and shared Realty Web sources. The Realty Web diff was confined
  to the REST build and a test. Framework retains the Paper suggestion helper
  outside the NeoForge compile set. Neither upstream economy nor Realty used
  it in a Java source reference. No pending upstream merge was needed.
- Fixed two NeoForge schematic messages. A deleted and recreated registration
  now reports an interrupted capture. Failed saves include the region name
  and log the cause. The Paper sources, schema and capture authorization
  remain unchanged. The Realty build passed with 49 NeoForge and 13 focused
  backend tests, including concurrent new-party creation and preview storage.
  The intermittent MariaDB teardown failure remains unconfirmed.

### Forced reload profile

Both Fabric clients were connected to the isolated NeoForge server. A test
mod timed server pre-to-post ticks while removing and restoring force tickets
for 16 remote chunks with 400 stocked barrels. Each row excludes its first
cycle, then covers six cycles with zero and 16 loaded chunks verified. Timing
is in milliseconds using nearest-rank percentiles.

| Workload | Ticks | Median | p95 | p99 | Max | Over 50 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Barrels before shop registration | 258 | 4.39 | 11.94 | 70.03 | 93.00 | 6 |
| 400 shops | 259 | 4.78 | 20.60 | 49.44 | 53.96 | 2 |
| 400 shops repeated | 258 | 4.67 | 19.67 | 49.74 | 51.16 | 2 |
| 400 shops with live trading | 259 | 3.51 | 19.84 | 46.62 | 50.31 | 1 |

An earlier warmup directly after a save and world preparation peaked at
192.93 ms without registered shops in the remote chunks. The settled runs
above were sequential, with the gameplay run after a long idle period.
Startup and JVM warmup make direct speedup claims unreliable.

All 18 measured shop cycles delivered 400 events each, at most 32 per tick.
The longest event-bearing tick was 32.70 ms. All three shop runs peaked
during reload with zero probe events on that tick. JFR covered the baseline
and first two registered runs. The 24 tick windows of at least 40 ms yielded
37 server execution samples, including palette counting, chunk deserialization
and heightmap work. None included Hibernia, Realty or Elements frames. Sparse
sampling cannot exclude their contribution. The registered p95 was higher
than the baseline. Keep the existing event budget, two financial workers and
five-minute recovery sweep. Long reloads remain possible.

### Gameplay and recovery

- During chunk cycling client1 paid client2 $17 while client2 confirmed a $10
  diamond purchase. An overdraw was refused. A $5 resale restored stock to
  25, with $0.50 and $0.25 tax. The registry held 401 active listings with
  7,225 units before and after restart. The two clients had died to mobs
  during the idle interval and respawned before these checks.
- After restarting without the probe, the non-operator was denied forced
  capture and bought the $100 freehold. At 100 blocks per tick, deleting and
  recreating the registration during a 9,261-block capture wrote no preview.
  A disposable MariaDB trigger then refused a preview write. The message
  named the region and reported the error. After removing the trigger a fresh
  capture saved 69 bytes. Deletion left zero regions and previews.
- All nine ledger transactions balanced individually and both marked bridge
  logs passed the main-thread SQL checker. These are scoped observations.
  Full installation and release regression remain in 8D.

## Batch 8B financial and storage reliability

Tested economy `b9897571` with Elements Economy `76c21c0` and Vault `155e9fc`.
The existing server stayed on port 25565. Both Fabric MCP clients joined an
isolated NeoForge server on 25585 with MariaDB 11.7. A separate native storage
server ran on 25586. No production deployment or historical migration.

### Linked inventory

- New stock vault registrations pair a random ID in Elements storage with
  the controller block entity. Stock reads and movement verify the owner,
  tag, controller and binding without loading missing chunks. Selecting a
  replacement cannot silently redirect every linked shop. Unlinking emits
  VAULT_CHANGED for each affected shop. Restocking avoids a duplicate scan.
- For the client run a data pack tagged a dispenser as a stock vault.
  The initial shop showed 18 plus eight diamonds. After one purchase the
  registry showed 25. Replacing the vault with one holding 21 reduced the
  registry and customer view to 17. The replacement retained all 21.
  Restoring the original block data restored overflow. The non-owner could
  neither claim nor remove the link.
- The owner placed a second chest next to a registered shop. Both halves
  carried the same marker. The customer opened the new half, saw 11 diamonds
  and bought one. The registry showed ten.
- A server-side probe exercised actual Create 6.0.10 item vault and
  Sophisticated Storage 1.6.32.2295 regular and gold barrel handlers.
  Across restart, both shops retained nine diamonds and the linked vault
  retained 12. After same-type replacement and reseeding, the raw counts
  were unchanged but the shop handlers exposed zero. Restoring only the
  shop marker restored its nine while the replaced vault still exposed zero.
  This checks a single controller, not multiblock reconstruction or every
  upgrade. The Fabric clients did not load these mods.

### Interrupted settlement

- With the shop full, a nine-second BEFORE INSERT delay held a customer
  sale while the owner unlinked and relinked the same vault. The changed
  registration invalidated the reservation. The seller retained the diamond,
  the balance stayed at $9,990 and the transaction rolled back.
- A disposable Treasury jar delayed the worker response for 14 seconds after
  payReserved returned. Transaction 7 was visible before the owner repeated
  the unlink and relink. Payment posted once for $5 and transaction 8 taxed
  $0.25. The new link received nothing. Trade
  `b6fff2e7-af63-4447-95d3-70912942a631` remained pending.
- Restarted with the unmodified release jar. Operator inspection reported
  paid, non-operator access was denied, and no automatic replay occurred.
  Confirmed the saved shop held 27 full stacks, the vault still held eight,
  and the seller held zero with a $9,994.75 balance. Restored the one missing
  diamond to the verified test vault and archived the intent through
  /shop deliveries resolve. The pending count dropped to zero without a
  second posting. Two further purchases succeeded.
- All four completed sales had distinct trade IDs. Tax totaled $1.75 and
  every ledger transaction balanced. Three marked server SQL windows passed.
  This simulates delayed delivery after commit, not a lost wire response.
  No delay code or test trigger ships with the release.

Elements Economy passed eight unit tests and built all configured version
targets. Runtime verification covered 1.21.1 only. No new release blocker
was observed in these scenarios. Legacy records keep positional semantics
until explicitly upgraded. Preserve manual review for ambiguous trades.

## Batch 8A test isolation and storage integrity

Started from economy `216577fe`. Tested Realty `b799809a`, Elements Vault
`155e9fc` and Elements Economy `015be13` on disposable worlds and databases.
Both Fabric MCP clients joined the NeoForge 1.21.1 test server. No production
deployment, historical repair or legacy shop migration.

### Shop identity and persistence

- Before the change an operator created a barrel shop and a customer bought
  one diamond. Replacing the barrel with a chest holding eight let the old
  shop sell another diamond from the replacement, leaving seven.
- New vanilla shops persist their ID on each block entity and a binding flag
  in shop storage. The optional Vault check lets Treasury suspend a mismatched
  listing on refresh. Menus, stock access and settlement validate the binding
  independently of the database refresh. Plain server links remain exempt.
- With the confirmation open, a fresh barrel at the same position retained
  all 12 diamonds and the buyer kept $9,880. A chest substitution was also
  refused. Restoring a copy of the original block data reactivated the listing.
  One purchase reduced stock from 16 to 15 and charged $10. After restart,
  the marker and stock survived and a second purchase reduced stock to 14.
- A double chest showed 11 across two halves. Clearing the second marker
  before confirmation closed the shop, left the balance at $9,860 and
  suspended the row. Restoring it allowed a $10 purchase. The database
  reported 10 and the two halves held six and four. Both post-change bridge
  windows passed the server SQL checker. The initial reproduction had a
  duplicate start marker and is excluded from that count.
- Identity follows saved block data. A full clone can reproduce the marker.
  Legacy records and third-party containers retain positional behavior.
  Linked storage has no new identity check. The test interrupted confirmation,
  not a committed payment. Registry refreshes used the shorter test interval.

### Standalone AE2 control

AE2 19.2.20, GuideME 21.1.22 and a measurement mod ran without Hibernia or
Elements. Three powered networks received 25 diamonds via grid insertion
and five via hoppers above ME interfaces. Two cells installed via block data
commands on assembled networks reported 30 from the grid but 25 on a copied
cell. The hopper-installed cell reported 30 through both paths. After a clean
restart the totals were 25, 30 and 25. Installing cells before adding interfaces
did not reproduce the split in the earlier control. Installation order and
method matter to this reproduction. No AE2 patch or automatic item replay.

### Realty preview lifecycle

- The upstream V17 table has no cascade. Delete the preview in the region
  transaction. Validate the registration ID under a row lock before saving
  a delayed NeoForge capture. Leave older orphan rows untouched.
- The non-operator was denied forced capture and bought the freehold for
  $100. The operator captured 9,261 blocks at 100 per tick. Deletion removed
  the 69-byte preview. Deleting and recreating the same name during another
  capture left the new registration without a preview. A fresh capture and
  deletion succeeded. The stale completion message referred to an unregistered
  region even though the replacement existed.
- All 878 backend tests passed, including rollback and same-name reuse.
  The 7F party race and subsequent teardown timeout did not recur in the
  focused or full run. No new retry policy was introduced.

### Regression evidence

- Business requests production READ COMMITTED isolation in its test pool.
  MariaDB 11.7 passed 801 Business and 15 test-support cases without an
  isolation override in the URL. Other suites keep the driver default.
- Explorer reproduced three failures with shared Redis under both UTC and
  America/Los_Angeles. Both passed without Redis. The integration project now
  disables the ambient response cache while rate-limit tests still use the
  dedicated Redis URL. All four combinations passed 48 focused tests each.
  The broader run passed 2,581 checks with four opt-in scale cases skipped.
  Those four passed separately at 35,000 transactions per day over four
  simulated days. This reduced run did not repeat the 30-day benchmark.
- Treasury release and 51 Elements package tests passed. Elements
  Economy passed seven tests and built the version matrix against locally
  built Vault artifacts. Only the 1.21.1 build was exercised in Minecraft.

## Batch 7F full regression

Tested Economy `9b2a45fe`, Realty `f76905b6`, framework `35ca975`, Elements Vault
`ada5015` and Elements Economy `f529ad8` then `5bbedf0`. Both MCP clients joined
a disposable NeoForge 21.1.268 server on loopback with Java 21, WorldEdit,
WorldGuard, LuckPerms and MariaDB 11.7. The test recovery interval was 20
seconds. No changes to financial concurrency, production settings or deployments.

### Automated results

| Suite | Passed |
| --- | ---: |
| Treasury, API, API plugin and REST | 927 + 27 + 120 + 566 |
| Business and API | 801 + 18 |
| Common, test support and framework | 156 + 15 + 97 |
| Elements Economy | 6 |
| Realty backend, NeoForge and REST | 876 + 49 + 345 |
| Realty UI and Economy Explorer | 274 + 2,585 |
| Deployment Python and Node scripts | 24 + 51 |

6,937 checks passed across the successful runs. Repeats count once. All six
Elements targets, Vault, economy release assembly and Realty Web built.
The count excludes the [Paper fixtures](NEOFORGE-PAPER-TESTS.md) and browser
screenshot matrices. Tests were forced to execute using a temporary Gradle
init script. Elements used JDK 21 after the default Java 25 failed in Gradle 8.
The economy build used the 7F starting revision for Spotless after an initial
Windows line-ending mismatch. Use the long Windows path for the server.
With the short PERENN~1 path, MixinExtras failed to initialize correctly
and WorldGuard reported an invalid SculkBlockMixin descriptor. The long
path worked with the original WorldGuard jar.

- CI-style MariaDB 10.11 passed the full economy suite. The MariaDB 11.7
  default repeatable-read pool failed 89 Business cases with stale writes.
  All 801 passed on 11.7 with the production READ COMMITTED setting.
- Realty's first 11.7 run reported an AccountParty concurrent insert conflict
  and a later lock timeout truncating tables before a PlotAccess test. The
  full rerun and two more runs of the 13 targeted tests passed. A causal
  link between those two errors has not been established.
- The first Explorer run with global Redis settings failed three assertions
  on rollup coverage, government accounts and statement balances. The full
  UTC run used RUN_INTEGRATION=1, RUN_ROLLUP_SCALE=1 and a dedicated
  RATE_LIMIT_TEST_REDIS_URL. All 170 files passed with no skips. Changing
  both the clock and cache settings does not isolate the original cause.

### Live results

- An operator and a regular player exercised a successful payment, refused
  overdraw, blocked administrative commands, firm creation, deposits, hiring,
  acceptance, firm chat and the diamond search menu. The buyer confirmed a
  $10 purchase alongside a $1 payment and sold back for $5 after restart.
  Taxes were $0.50 and $0.25. The barrel and registry both returned to 25,
  with zero diamonds on the buyer. All 22 transactions balanced. Materialized
  balances agreed with postings. No traced server-thread database checkouts
  appeared in the three marked gameplay windows.
- Treasury was primary on a fresh install, yet the operator received a
  currency setup prompt. Elements now recognizes an active external primary
  before asking. Both source variants were updated. After rebuilding, the
  operator rejoined without the prompt and the real sale completed.
- The browser showed four live regions, activity for the buyer and tenant,
  the correct government landlord and one extension out of five.
- A disposable Realty jar replaced the balance supplier with a throwing
  supplier inside the existing reservation guard. Buy, rent and extend each
  failed before debit. Contract rows, lease dates, offer and payment tables,
  both histories, ledger count and latest ID, and balances matched the prior
  snapshot. The offer tables were empty. All three operations succeeded
  after disabling the fault. The final restart used the stock build output.
- Direct purchases named a personal, business and mapped group buyer.
  For the sweep, three separate fully paid offer fixtures were inserted into
  the isolated database. This exercised finalization, not funding those offers.
  All three finalized once and no payments remained pending. WorldGuard
  assigned client2, the business proprietor and g:regents respectively.
  Both child landlords transferred to the group. The occupied child retained
  client2 and the vacant child had no owner. A new $2 rent went to the
  mapped business account and the refund reversed it. Sync reported zero
  changes and both clients rejoined to verify the persisted state.
- Client1 flew from x=100 to x=602 in spectator mode with client2 present.
  Four 100-tick samples had p95 of 10.1–15.5 ms and p99 of 15.4–40.4 ms.
  Of 255 JFR server-thread execution samples during travel, 228 had a Chunk
  frame and none sampled ElementsShopSync or StockChanges. This was a
  short travel test with one shop and concurrent builds. It cannot exclude
  stalls during a 400-shop forced reload.

## Registry recovery and chunk loading after 6F

On a disposable NeoForge 21.1.268 server with Java 21 and MariaDB 11.7,
400 single-offer barrels occupied 16 chunks. The fixture used one admin shop,
399 player shops, no connected players and a 20-second test recovery setting.
Production keeps two financial workers and the 300-second recovery interval.

### Physical listings

Replacing one player barrel and the admin barrel with vanilla air reduced
active listings from 400 to 398. Both stayed inactive after a restart with
the chunks unloaded and after loading the empty positions. The neighboring
shop retained its nine diamonds. Restoring both barrels brought the count
back to 400. The player listing reported seven diamonds instead of the old
13. The final build also started with two deliberately inactive fixture rows
and restored them only after loading their barrels.

Treasury reads resident chunks without tickets and keeps Elements records
intact. A confirmed air block at either recorded half suspends the listing.
Unloaded chunks and unknown blocks do not prove removal. Restoration checks
for block entity states, so it cannot identify a different container installed
at the same position. Plain server links are exempt. Vault does not distinguish
legacy untimestamped admin shops from plain links. Commands bypassing normal
inventory events can still take until a chunk load or recovery sweep.

### Controlled chunk profiles

A temporary server mod measured pre-to-post tick duration and counted shop
events. Each run warmed the area, then removed and restored force loading six
times with both corners checked unloaded and the far corner checked loaded.
The same saved barrels remained for the empty registry control. The previous
listener was compiled from Elements Economy `0bf7cc0` and substituted only in
a disposable jar. The revised listener is `f529ad8`. Each registered run
delivered 400 events per cycle, 2,400 in total.

| Registry and listener | Peak events/tick | p95 MSPT | p99 MSPT | Max MSPT |
| --- | ---: | ---: | ---: | ---: |
| Empty registry | 0 | 2.42 | 36.12 | 191.16 |
| 400 shops, previous listener | 400 | 5.76 | 47.57 | 238.54 |
| 400 shops, bounded listener | 32 | 3.70 | 35.67 | 154.54 |
| 400 shops, final build | 32 | 4.07 | 45.96 | 236.94 |

The event cap held. Timing varies with JVM warmup and chunk scheduling.
JFR sampled Minecraft heightmap priming and chunk work around the slowest
reload of both bounded runs. A 191 ms tick occurred without any registered
shops. These short tests do not establish a fixed latency improvement or
justify changing Minecraft chunk generation. The earlier 6F payment stress
tests used a different workload.

All six Elements build targets, six Elements tests, 50 Treasury Elements
tests and release assembly passed. No production deployment.

## Batch 6F payments, recovery and automation

Economy `5609ac9d`, Realty `f76905b6`, Framework `35ca975`, Vault `ada5015`.
Compared Elements Economy `14a41be` with `0bf7cc0`. Two isolated loopback
servers ran NeoForge 21.1.268, Java 21 and separate MariaDB 11.7 containers.
No existing world, database or deployment was used. The two financial workers
and the 300-second recovery setting were unchanged.

### Players, redirects and outages

Both Fabric MCP clients traded through real menus while a disposable server mod
submitted one-cent Vault transfers. With both buyers confirming the same business
offer together, one purchase succeeded and the other received a busy response.
Alternating attempts then succeeded. Two UUIDs redirected to DCGovernment
participated in transfers against separate counterparties. In the final
11,000-transfer run the government account had 5,500 transfer postings, no net
change from those transfers and no postings to either redirected personal account.
The corporate account earned $85.50 on nine $10 sales after $4.50 in tax.

| Test | Successful / submitted | p95 success latency | p99 success latency |
| --- | ---: | ---: | ---: |
| Two clients and six-second sale insert delay, 80/s | 7,555 / 8,000 | 51.96 ms | 100.74 ms |
| Four minutes with redirects and three database stops, 60/s | 11,944 / 14,400 | 51.83 ms | 1,600.50 ms |
| Final build with redirects and six menu purchases, 100/s | 11,000 / 11,000 | 51.80 ms | 102.56 ms |

The count is transfers, excluding shop sales. All other submitted requests in
these runs completed exceptionally. The long tail during outages matters even
when p95 looks normal. The completed runs above matched their
respective ledger counts. One earlier run lost its probe counters to a Windows file-sharing error.
It was excluded from timing comparisons and repeated using atomic command
publication. Including that partial run, the two-client database contained
34,329 unique Elements transfers and 22 sales. All postings balanced and
materialized balances matched. Each sale had exactly one matching trade ID,
payment key, tax key and applied or reviewed journal record. Final inventory
counts conserved 42 diamonds and 32 emeralds, including ten hopper inputs.

### Taxed delivery interruptions

A test-only JDBC wrapper in a disposable copy of Treasury simulated a lost
reply after commit and separately delayed a commit until shutdown had begun.
The original jar was restored before recovery. Each paid trade left one $10
payment, one $0.50 tax, one sale and an unresolved journal. In both cases
stock decreased by one and the saved buyer inventory had not increased.
After restart the operator command reported both as paid. A retry was refused.
After checking the stored inventories, postings and markers, the operator
supplied one missing item to each test buyer, saved and verified the world,
then archived both with `paid reconciled`. No automatic replay occurred.
A lost reply was simulated at the JDBC boundary. The independent database
stops did not target a particular commit packet.

### Storage

- With a taxed sale blocked in SQL, hopper inputs reached the finite chest.
  The lower hopper did not extract. More input arrived while the first paid
  delivery was awaiting its simulated reply.
- A server-side NeoForge test player used the Elements confirmation path on
  a chest linked to a native Create 6.0.10 item vault. During the six-second
  insert delay, a chute fed eight diamonds into the vault. Extraction returned
  zero. One diamond reached the buyer, leaving 18 in the chest and eight
  in the vault. After nine more inputs, direct shop owner reassignment
  detached the vault. The 18 and 17 counts remained separate after chunk
  cycles and restart. The native storage run used no Fabric clients.
- Powered AE2 19.2.20 reproduced the earlier discrepancy before unloading.
  Two drives populated with a cell via block-data commands each reported
  30 diamonds through the ME grid and cache while a copy of the physical
  cell held 25. One of those interfaces had no shop. Both reloaded at 25.
  A hopper-installed cell showed 30 on all three reads and retained 30.
  Another command-installed cell also retained 30. The discrepancy can occur
  without a shop and was already present before shutdown. The exact AE2
  trigger remains unresolved. Use normal insertion and compare the physical
  cell with the network before relying on a persistence result.
- The Sophisticated Storage 1.6.32.2295 diamond barrel held 30 diamonds.
  A 132-slot netherite barrel with the tier 2 stack upgrade held 169 diamonds
  when a test player began a purchase. During a four-second SQL insert delay
  an external insert added 20 and an extraction of five returned zero. The
  buyer received one. Registry stock was 188 and space was 33,604, equal to
  132 times 256 minus 188.
- A test interface removed via `setblock ... air` remained registered in
  Elements and active in Treasury after restart with zero stock and space.
  Rechecked the loaded block with `execute if block`. This bypassed normal
  shop removal. No blanket deletion based on missing capabilities was added.

### Chunk profile and payment history

Five unload/reload cycles per run covered 16 chunks with 400 barrel shops
and a separate storage area. The probe confirmed the far corner and ME drive
unloaded every cycle. Each run completed 8,000 transfers at 80/s. Tick
samples cover server pre-to-post events, excluding the wait for the next tick.

| Elements Economy | Tick samples | p95 MSPT | p99 MSPT | Max MSPT | p95 transfer |
| --- | ---: | ---: | ---: | ---: | ---: |
| 14a41be | 2,096 | 0.51 | 47.48 | 229.34 | 51.41 ms |
| 0bf7cc0 | 2,176 | 0.52 | 9.38 | 227.57 | 51.42 ms |

JFR sampled `Accounts.record` in 44 of 119 server-thread execution samples
before the change and 3 of 77 afterwards. The store now prepends under the
collection lock and copies the incoming entry only. Reads and asynchronous
saves retain detached snapshots. All eight test histories persisted 50
entries in descending time order. Chunk deserialization and heightmap work
appeared near a slow reload. Neither run sampled ElementsShopSync in those
stacks. These short runs have different sample counts and warmup conditions.
They do not establish a repeatable p99 improvement or eliminate the maximum
tick spike. No scan budget change was justified.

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

## Batch 6E ordered transfers, storage and overload

The test mod called Vault transferAsync through the shipping provider on
NeoForge 21.1.268, Java 21 and Docker MariaDB 10.11. The disposable world
had 400 loaded player shops plus one server shop. No network clients were
needed. This measures transfers and inventory refreshes, not purchases per
second. The temporary mod supplied no executor or account routing.

The ordered worker checks redirects, collisions and onboarding before scheduling.
Two commit workers share the existing admission budget. An account conflict
on either side waits for the earlier operation, even if the player UUIDs
differ. A shared UUID waits before lookup as well. Redirects take the exclusive
path. Tests block a payment to verify overlap for independent pairs and prove
that an alias and a settlement wait, including after an exceptional completion.
The existing lost-reply integration test still checks the deduplication record.

| Final build workload | Completed / offered | p95 latency ms | p95 MSPT | Peak outstanding |
| --- | ---: | ---: | ---: | ---: |
| Four independent pairs, 160/s | 3200 / 3200 | 51.74 | 0.36 | 18 |
| Eight-account ring, 80/s | 1600 / 1600 | 51.43 | 0.31 | 8 |
| Four chunk cycles, 120/s | 14400 / 14400 | 51.69 | 0.29 | 18 |
| MariaDB stop and restart, 80/s | 566 / 1200 | 51.84 | 0.17 | 128 |
| After recovery, 80/s | 800 / 800 | 51.47 | 0.21 | 8 |

Latencies cover successful requests only. The outage produced 633 exceptional
completions and one backend error. The queue drained without resubmission.
A separate single-tick burst attempted 32 debits of 9,000 from one account
holding about 10,000. One succeeded and 31 returned insufficient funds.
Across both builds and warmups, 23,141 unique payment keys had balanced
two-posting entries, and materialized balances matched the ledger. For
23,138 one-cent payments on eight test accounts, each signed counterparty
sequence in transaction ID order matched successful requests in submission
order. The remaining three were two warmups and the winning debit. Neither
gameplay trace recorded a server-thread checkout. Stopping the disposable
database did not guarantee interruption at the precise commit boundary.

The two-minute chunk run removed and restored 16 forced chunks four times.
The sampled far corner unloaded each time. Peak dirty backlog was 368 and
one tick exceeded 50 ms (68.37 ms). The soft budget limits registry scans,
not world loading. Treasury's sampled peak was two active connections of 11
during churn with zero waiting. Samples can miss shorter checkouts.

### Powered automation and upgraded storage

- Create 6.0.10 transferred six diamonds through a chute into an item vault.
  The registry rose from 13 to 19. The chute below did not feed its barrel.
- Sophisticated Storage 1.6.32.2295 with a tier 2 stack upgrade accepted 139
  diamonds in a slot with limit 256. External extraction returned zero.
  Simulated capacity reported 33,653 free units across 132 slots after
  restart, equal to 132 times 256 minus 139.
- A powered AE2 19.2.20 interface exported eight diamonds to a 1k cell.
  After the initial edit the local registry returned to zero in two seconds.
  The cell's 33 diamonds survived all four chunk cycles. Another seven brought
  the cell to 40, verified in both block data and the ME network after a
  clean restart. This test does not certify all network configurations.
- In the earlier fixture the ME cache reported 30 before restart and 25 after.
  The drive had been populated by a block-data command during setup. No
  physical pre-stop count was captured that time. The cause remains unknown.
  The follow-up stock event corrects stale local counts and cannot guarantee
  external cell persistence.

The release and 919 Treasury tests passed alongside the 1.21.1 Elements jar
and the versioned assembly using the paired Vault sources. The stock event
and slot logic are mirrored in version-neutral source.

## Batch 6D worker and storage measurements

Isolated NeoForge 21.1.268, Java 21, local Docker MariaDB 10.11, Treasury
`b18f878a`, Elements Vault `ada5015`, Economy `2874a6d`. A test-only mod used
the same bounded submission, asynchronous Treasury transfer body, SQL and
server-thread completion dispatch for all lane counts. It substituted FIFO
executors for the shared executor and called the backend directly. These are
backend figures without Vault event dispatch, player traffic or shop delivery.
Eight seeded personal accounts with no redirects formed four fixed pairs.
Both directions for each pair always used the same executor. Each short run
offered 15 seconds of one-cent transfers at 20 TPS, plus drain time.

| Workers | Offered/s | Completed | Rejected | p95 completion ms | Peak outstanding |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 160 | 1640 | 760 | 1250.68 | 128 |
| 2 | 160 | 2400 | 0 | 50.91 | 18 |
| 4 | 160 | 2400 | 0 | 51.60 | 16 |
| 4 | 240 | 3600 | 0 | 51.30 | 24 |
| 2 | 120 | 1800 | 0 | 51.02 | 12 |

Two workers are worth investigating for independent transfers. Keep the
production FIFO until a scheduler can sequence both resolved ledger IDs,
including aliases and shared destinations, with barriers for routing changes,
settlements, recovery and shutdown. UUID partitioning alone can reorder
operations on redirected accounts. Database row locks prevent concurrent
writes but do not guarantee submission order.

### Sustained load and ordering

Each cycle removed and restored force loading for 16 chunks containing the
400 player shops. The far corner's loaded state changed on all eight cycles.
No clients were connected. MSPT measures the previous tick. Outstanding
includes accepted work through completion dispatch.

| Run | Transfers | Cycles | p95 latency ms | p95 / max MSPT | Ticks over 50 ms | Peak outstanding | Peak active / total DB connections |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 4 workers, 160/s, 120 s | 19200 | 5 | 51.42 | 0.25 / 211.00 | 3 | 46 | 4 / 14 |
| 2 workers, 120/s, 72 s, new scan | 8640 | 3 | 51.27 | 0.27 / 62.61 | 1 | 18 | 2 / 10 |

Both completed without rejection. No waiting borrowers were sampled and
neither gameplay trace showed a server-thread SQL checkout. The largest
spikes coincided with chunk restoration and 368 pending dirty listings.
Different offered loads and JVM warmups preclude attributing the difference
in maximum MSPT to the scan optimization.

A separate ring of 1,200 public Vault API calls at 60/s on the production FIFO
overlapped senders and recipients across eight accounts. All completed, with
51.69 ms p95 latency. Per-account sequences of signed counterparties in
transaction ID order matched the successful submission sequences for 40,888
payments across the eight accounts, including warmup. Two additional warmup
payments used separate accounts. All 40,890 payments had unique keys, two
balanced postings apiece and matching materialized balances. This checks the
tested routes only. It does not prove arbitrary overlapping graphs safe for
parallel execution.

### Inventory cost and recovery

A flat test world held 400 single-offer, loaded player shops and a server
listing. The probe measured registry.stock on the server thread once per
tick per inventory, 368 samples before and 400 after Economy `3f17765`.
Times below are microseconds. Runs had separate JVM warmups, so small
differences should be treated as noise.

| Storage | Slots | Mean before | Mean after | p95 before | p95 after |
| --- | ---: | ---: | ---: | ---: | ---: |
| Create 6.0.10 item vault | 20 | 16.61 | 13.71 | 30.60 | 31.70 |
| AE2 19.2.20 sky stone chest | 36 | 20.79 | 10.64 | 28.80 | 22.40 |
| Sophisticated Storage 1.6.32.2295 netherite barrel | 132 | 211.47 | 15.09 | 234.70 | 47.60 |
| AE2 interface | 9 | 28.74 | 25.64 | 61.20 | 62.10 |
| Vanilla barrel | 27 | 10.23 | 3.99 | 13.30 | 6.10 |

Guarded capability inserts of 7, 9, 11 and 13 diamonds respectively reached
the four modded stock rows. Each attempted extraction of three moved zero.
Stock and estimated capacity survived reload. These were real mod blocks,
without a powered ME network, moving contraption or storage upgrades.

The old capacity simulation repeatedly visited the same slots for each full
stack. The replacement counts full stacks and the final partial stack in
one pass. A seeded in-game comparison matched 20,000 cases across stack sizes
1, 16 and 64, count-dependent filters, oversized stacks and slot limits.
Newer versions retain their native transactional insertion overrides.

For a hypothetical 400 netherite barrels, mean snapshot cost projects to
6.04 ms per sweep, or 0.005 ms per tick at 60 seconds and 20 TPS. This
excludes lookup, publication, GC and chunk costs. Even the slowest measured
post-change p95 projects to about 0.021 ms per tick at 60 seconds for
400 identical shops. A controller targeting 0.1 ms per tick would choose
a 60-second floor for every tested mix. No adaptive policy was enabled.
Retain the configured interval and measure full refresh cost on larger
networks before using it to change cadence. Slowing recovery cannot prevent
spikes from chunk-load events.

## Batch 6C load and inventory checks

Baseline `6ceb559d`, Elements Economy `e436971`, Vault `ada5015`. Isolated
NeoForge 21.1.268 on Java 21, local Docker MariaDB 10.11. A temporary test
mod registered a 20 by 20 grid of loaded single-offer diamond shops with
holograms off. One server shop was also present. Two Fabric clients raced
to buy from the server shop. The synthetic load used alternating one-cent
Vault transfers between their accounts, not hundreds of network clients.

| Offered transfers/s at 20 TPS | Completed | Rejected | p95 latency ms | p95 MSPT | Peak outstanding | Peak active connections |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 20 | 240 | 0 | 52.48 | 1.48 | 2 | 1 |
| 60 | 600 | 0 | 52.92 | 1.53 | 6 | 1 |
| 80 | 800 | 0 | 52.09 | 1.07 | 8 | 0 |
| 100 | 1000 | 0 | 354.99 | 1.10 | 43 | 2 |
| 160 | 1065 | 535 | 1350.80 | 1.53 | 128 | 2 |
| 256 in one tick | 128 | 128 | 1299.60 | 1.39 | 128 | 1 |
| 80 plus shop races | 960 | 0 | 100.29 | 1.46 | 13 | 1 |
| 80 after fixes, 60 s sweep | 800 | 0 | 100.13 | 1.31 | 11 | 1 |

Latency measures successful requests through future completion. Tick samples
include the cooldown before switching phases. The mixed phase had one 67.73 ms
tick after transfers finished. Idle p95 went from 1.20 to 1.50 ms after adding
400 shops, before the first populated sweep. Registration peaked at 46.51 ms.
These short runs don't establish a production capacity limit.

Outstanding counts include queued work, the running operation and completions
waiting for delivery. The burst filled all 128 permits with one active connection
and no completions, leaving at least 127 waiting for execution. Completion
backlog peaked at six. Treasury Hikari samples taken once per tick saw 10-11
total connections and zero waiting borrowers. Short checkouts can fall entirely
between samples. Keep bounded admission and ordered settlement. Increasing
pool size alone has little support here.

Database reconciliation found 5,593 distinct payments across both runs, each
with two balanced postings. All three concurrent purchase races produced one
winner and one contention refusal. Stock fell from three to zero and the
clients received two diamonds and one diamond respectively.

### Stock propagation

- A single tick with 400 guarded inserts left 368 dirty listings after the
  first batch. At 32 per tick the batch cleared in 13 ticks.
- A hopper fed four diamonds into a shop with one. The hopper below extracted
  none. Right-half double chest insertion raised combined stock from one to six.
  A test NeoForge two-slot ItemStackHandler raised stock from one to four.
  Guarded extraction moved zero in both handler tests.
- Two shops sharing a tagged dispenser both reflected the initial vault insert.
  Automatic restock previously left the sibling at ten when only one remained.
  With Economy `2874a6d`, a repeat deposit of five and restock left physical
  counts of 15 and one, an empty vault and matching registry rows in the same
  second. This covers the shared inventory path. Real third-party multiblocks,
  networks and complex filters still need separate measurements.
- Direct backing-store edits bypass the guard. One took about 176 seconds to
  recover at the old default. With the scheduler fix and a 60-second interval
  another took about 49 seconds. A raw replacement of 380 barrels reached
  all 380 registry rows over 59 seconds, with the last update about 71 seconds
  after replacement. Subsequent unchanged sweeps left their timestamps alone.
  Sweep order and rebuild timing affect delay. The setting is not a deadline.

### Recovery policy

Start scanning as soon as the first rebuild drains. Previously the first
interval could be spent on an empty set. The scheduler test verifies distribution
for 400 entries at 20, 60 and 300 seconds. In the 2,594-tick window covering
the barrel updates and subsequent steady scans, mean MSPT was 1.12, p95 1.39
and max 6.96. The fill command itself was in a separate phase.

Keep 300 seconds as the general default. At 400 shops, 60 seconds averages
one scan per three ticks instead of one per fifteen and is a reasonable
opt-in for faster correction. Inventory cost varies by handler and offer count.
Before automating interval changes, measure scan time on large modded inventories
and test sustained load with chunk churn. A count-only rule would miss that cost.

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

### Measurement and tests

- Local MariaDB 10.11, persistent JDBC connections, one leading 500 ms sleep
  followed by 128 SELECT 1 requests. Across two runs p95 completion from enqueue
  was 536–541 ms with one worker, 34–36 ms with two and 19 ms with three.
  Without the stall it was 36–45, 19–22 and 13–14 ms respectively. This is a
  queue experiment, not a production throughput estimate. Use one extra reader
  for displays. Parallel payments would complicate reservation and account ordering.
- The saturation test blocks the writer, admits 128 requests, rejects 1,000 more,
  serves a preview, drains required work and then accepts new requests. Interactive
  limits exclude registry writes, receipt retries, delivery acknowledgments and
  other non-droppable work. A long outage can still accumulate maintenance work.
  The five-second age check runs when dequeued. It cannot interrupt JDBC.
- Two Fabric clients used an isolated NeoForge 1.21.1 server with WorldGuard.
  An old Economy jar produced four traced checkouts from balanceAsync. The new
  jar produced zero in the marked window covering login, Treasury balance, pay,
  leaderboard, Business firm list, Realty list and info, an API transfer and a
  server-shop purchase. A second window forced Elements commands on and used
  a temporary command prefix to test them independently of competing roots.
  Both balance routes worked. An event changed $1 to $1.25 and the payment
  message, balance events and ledger agreed. Insufficient funds were rejected.
- During a nine-second ledger delay the other client saw a live shop balance
  and /list responded. A queued request expired before execution. Pausing
  the test database for about eight seconds did not stall /list. No late
  payment appeared and balance reads recovered after resume.
- The [trace check](NEOFORGE.md#queue-limits-and-sql-regression-testing)
  failed the old window and passed both new ones. It detects checkouts at
  the instrumented pools, not statements on borrowed connections.
  Treasury build and release passed with 915 tests, Business with 797 and
  Realty NeoForge with 37. No skips or failures. The additional Elements
  versions assembled against an isolated Maven repository.

## Batch 6A financial reliability

Baseline `c19eefd5`. Treasury build and release passed with 913 tests, zero failures
and zero skips. Changes are confined to Treasury, its tests and these notes.
No migration, Elements interface change or change to prices, taxes or permissions
for existing commands. See [operator review](NEOFORGE.md#operator-review).

Two distinct MCP clients used a disposable NeoForge 21.1.268 server, MariaDB
10.11 and a local connection fault injector. The isolated server omitted WorldGuard
after a SculkBlockMixin descriptor failure. Region protection was outside these tests.

- Cutting the connection before forwarding COMMIT left zero sales. Restart archived
  the new read-only purchase without touching inventory. A legacy file from the
  same scenario lacked proof and remained under review.
- Forwarding COMMIT but dropping the reply left one $4 sale, no delivered item
  and a paid intent. Retry was blocked. A false unpaid confirmation, non-operator
  resolution and repeated resolution were refused. After manual correction the
  operator archived the intent without additional postings.
- Forced JVM termination during the sale insert rolled back. Killing the process
  after a $10 payment during the tax insert left a paid intent, no second diamond
  and no completed tax posting. Check tax separately during manual reconciliation.
- Killing the JVM after a $4 delivery and before the next save reverted the buyer
  from two diamonds to one and stock from two to three. The payment persisted.
  Repeating with the session marker preserved timestamped evidence outside daily
  rotation and warned the operator without replay. Normal shutdown cleared the
  marker. This is evidence for manual review, not an atomic inventory save.
- A test-only mod provided a two-slot NeoForge item handler on a beacon with
  any-inventory enabled. Automated extraction via the guarded capability took
  nothing. Direct removal through the backing handler during a six-second delay
  prevented payment. A normal purchase moved one diamond and recorded $0.50 tax.
  This does not cover every third-party storage mod or persistent storage format.
- Reloading Elements during a delayed insert invalidated the old quote. Stopping
  during another delayed insert saved the world without adding a sale. These
  were process and socket interruptions, not physical power-loss tests.

## Batch 5B asynchronous settlement

Baseline `a953cb7b`. Vault `d0301ae` and Economy `d7064be` add opt-in provider
interfaces. Other providers retain the synchronous path. No schema migration.
The player transfer API and paid shop menus use a FIFO worker. Only the worker
waits for the short game-thread reservation. The ledger and sale insert roll back
on a declined reservation. The game thread checks stock, item components and
capacity again before moving items. A component mismatch can reject a trade that
a less strict shop filter would accept.

### Verification

Treasury build and release passed with 909 tests and no skips or failures.
The transfer integration test threw after a real database commit and recovered
the original balance events' inputs by checking the posting key. Vault published
to an isolated Maven repository and the corresponding Economy versions assembled.
Only 1.21.1 was tested in game.

Two distinct Fabric clients used an isolated NeoForge 1.21.1 world and MariaDB.
The existing server and its data were left alone.

- Two buyers competed for one diamond. One paid and received it. Full inventory,
  insufficient funds and the non-operator account-clear attempt were refused.
  The operator's $2 sale was exempt and the regular player's tax was $0.04.
- A $10 player-shop purchase and $5 resale recorded $0.50 and $0.25 tax.
  A free shop purchase added a sale without a ledger entry.
- During a nine-second sale-table lock the server answered /list. A guarded
  hopper could not extract stock. Changing the source or disconnecting before
  reservation prevented payment. A forced sale insert error moved no items.
- Disconnecting during a delayed tax posting after payment left an intent.
  Restart found the committed payment, refused a repeat trade and did not
  redeliver. Repeating after the tax metadata fix recorded $0.50 even without
  delivery. See [recovery steps](NEOFORGE.md#interrupted-financial-operations).
- A test-only subscriber cancelled one transfer and changed another from $1 to
  $1.25. Pre, Post, both balance events and completion ran in order on the game
  thread. The cancelled transfer emitted no success events.
- With `-Dhibernia.traceServerSql=true`, the exercised post-change paths logged
  zero server-thread checkouts. This measures connection acquisition, not all SQL.
  Synchronous provider calls, other mods and optional commands still need separate
  coverage. A slow writer can delay unrelated shops and transfers. File writes
  for sale metadata can still cost tick time.
- Inventory and MariaDB cannot commit together. Interrupted deliveries require
  review. A hard power loss between delivery and world save was not simulated.
  Tax collection remains separate from the ledger payment. No automatic retry
  of an ambiguous payment or of an inventory mutation is safe.

## Batch five financial work, first pass

Baseline `e5cea086`. Elements Vault `bb1f4aa`, Elements Economy `6c4d57f`.
No new migration. Treasury build and release passed with 905 Treasury tests,
zero skips or failures. Built the 1.21.1 Elements jars, published the additional
Vault versions into a disposable Maven repository and assembled the matching
Economy versions. Only NeoForge 1.21.1 was exercised in game.

- Two Fabric MCP processes both identified as client2. Tested sequentially on
  an isolated server. The first opened the ordinary sign editor in one click.
  The second checked /bal and a denied account clear. No distinct-player race test.
- An operator assigned a government account. With the mapping table locked for
  ten seconds, /list still responded, a duplicate clear was refused and the first
  completed on unlock. The database had no remaining assignment. Reusing an ID
  after a failed removal and a restart still warrants checking the stored mapping.
- Paid trades use a Guice-managed MyBatis transaction around transferChecked and
  insertSale. A duplicate trade ID with a fresh ledger request rolled back both
  postings in MariaDB 10.11. The integration suite also exercised duplicate
  payments and replay of a paid receipt without creating a second sale.
- An injected INSERT failure in a disposable database left the Fabric buyer with
  $10,000 and no diamond. A $4 purchase and $2 resale left $9,997.96, tax $0.04
  and two sales. With the preview changes, a second round left $9,995.92, tax
  $0.08 and four sales. A further forced failure changed neither items nor money.
- An accounts table lock delayed the shop balance while the menu opened. The
  amount populated after unlock without a server-thread checkout. Before and
  after preview changes, one successful buy, one taxed resale and one rejected
  purchase generated 64 and 26 server-thread checkouts respectively. The order
  of the rejected purchase changed. This is a trace comparison, not a benchmark.
  Player-owned sell capacity and third-party providers were not exercised live.

### Remaining financial work

Treasury /pay already uses the framework's async command path. Elements
transferAsync still schedules the synchronous transfer on the game thread.
The optional methods added here are for display only. Settlement, inventory
mutation and local journal writes can still stall the server. Tax and stock
are finalized after payment. SQL cannot prove whether a Minecraft save includes
an item delivery. A lost commit acknowledgement can also leave a trade ambiguous.

Before deferring settlement across ticks, preserve a stable trade ID and the
exact item components, reserve source items and destination capacity, and
revalidate the shop, player, quote and inventory on the server thread. Test
disconnect, unload, hopper access, simultaneous buyers, server shutdown and
restarts on either side of payment and delivery. Recovery must distinguish a
known rollback from an unknown commit and avoid automatic double delivery.
The journal tested here repairs sale metadata only.

## Batch four performance verification

Baseline `ddc17a10`. No Elements API, version, schema or configuration changes.

- **Realty.** Load world-scoped sign positions and region names before publishing a
  backend. Ordinary signs pass through on an index miss even while a chunk query
  is pending. Linked signs can wait for the profile. Registration, deletion and
  rename maintain the index. World registration uses immutable identifiers.
  Region suggestions and fallback lookup no longer issue SQL. Direct external
  edits to the tables can leave the index stale until backend replacement or restart.
- **Commands.** Resolve player identity on the server, then resolve accounts on
  workers. Queue region creation, deletion, subregion creation and landlord updates
  per region. Recheck the backend and captured world state before applying results.
  WorldGuard and SQL remain separate stores. An interrupted operation or concurrent
  external edit can require reconciliation. The occupied check and deletion are
  separate database calls.
- **Market.** The existing FIFO market worker now handles structural writes,
  missing-shop reconciliation and position retirement. Capture Minecraft item
  metadata and stock before submitting. Reject superseded callbacks and schedule
  a fresh inventory check after publishing. Search preparation now runs database
  reads off-thread. Display-only quotes use the previous refresh and conservatively
  show no spending capacity until the first response. Preview preferences use the
  server default until the stored preference arrives. Interactive quotes and
  settlement retain the live synchronous contract.
- **Diagnostics.** Add `-Dhibernia.traceServerSql=true` to a disposable server's
  JVM arguments to log stack traces when the shared Hikari or Realty session pool
  checks out a connection on the thread named `Server thread`. Disable after
  testing. This measures connection checkouts, not SQL statements, filesystem
  stalls or third-party pools.


### Batch four results

- Parent `3544dec4` and Realty `3ae032ce`. Release, build, framework tests,
  Realty NeoForge build and backend tests passed with MariaDB 10.11 available.
  XML reports including cached results showed 3,547 tests with zero failures
  or skips across Realty NeoForge (36), Realty backend (876), Treasury (900),
  Business (797), common (156), framework (97), REST (565) and API plugin (120).
- Used two Mineflayer clients (operator and ordinary player) on an isolated
  server. With RealtySign locked for ten seconds and four database sessions
  waiting, an ordinary oak sign opened its editor on the first click and the
  server answered /list. A registered freehold sign showed price and owner.
  Exercised freehold and leasehold creation and deletion, sign registration
  and removal, region completions, group, levy and fee commands, /bal, /firm
  list, /find fallback and persisted preview changes.
- Initial traces identified world registration, preview and redirect lookups.
  After corrections the final traced run recorded zero server-thread connection
  checkouts on exercised paths. Leasehold sign click output and subregion wand
  flow remain unverified. No throughput benchmark was run.
- A two-item shop showed 17 diamonds and 20 gold. Ten seconds after /item replace
  changed the diamonds to nine the registry still showed 17. /economy reload
  corrected it to nine and retained 20 gold. Keep the five-minute recovery sweep.
  This run did not wait for the sweep itself.
- Direct server-account mapping operations and some display-name cache misses
  can still block. The test server was stopped and its disposable database
  removed. No deployment to the existing server.

## Batch three performance verification

Baseline `2b2d0aaa`, Realty `fe4bf141`. No schema or configuration changes.

- **Shop reloads.** Rebuild up to eight queued listings per tick and stop starting
  more after 2 ms. Re-read the live shop by ID. Edits, removals and another reload
  supersede pending work. A 5,000-key simulation checked the cap and cancellation.
  Registry rows can lag during a large rebuild. The initial inventory of positions,
  missing-row reconciliation, individual SQL calls and event-driven structural edits
  can still block. The budget cannot interrupt a slow call.
- **Treasury.** Read only active offer keys, quantities and capacities at the exact
  block. A database failure now enters the retry path instead of appearing empty.
  Reuse the validated account in the ledger memo, initiator and sale record.
  Settlement and the local journal still complete inline to preserve rollback and
  replay behavior. No whole-server latency benchmark was performed.
- **Realty.** Run sign writes in order per block and serialize tag mutations.
  Move sign lists, schematic authorization, subregion deletion previews and text
  searches to workers. Region suggestions read IDs without resolving contracts.
  Searches and suggestions each share a display snapshot for up to one second.
  A cold click waits on the chunk read. An ordinary sign can require another click
  until the index loads. Registration, deletion and fallback lookups for regions
  absent from WorldGuard can still involve synchronous database calls.
- **Live checks.** Two disposable protocol clients on NeoForge 21.1.268 and
  MariaDB 10.11 exercised registration, listing, sign clicks, removal, tags and
  a 567-block schematic. Five rapid tab requests shared one SQL region list.
  Two searches from different clients shared another. A two-offer fixture survived
  restart and reload. The non-operator paid $1.25 for a diamond, stock fell from
  17 to 16 and the seller received $1.19 after $0.06 tax. In admin mode a $1.25
  gold sale recorded no personal owner, tax or finite stock. The seller balance
  stayed unchanged. A client helper file lock reset connections during teardown,
  after assertions. The server saved and closed normally.
- **Build.** Order release staging after the common source scan when both run.
  The root build and release, framework tests, Realty NeoForge build and backend
  tests used the existing local dependencies. Reported passing tests include 899
  Treasury, 797 Business, 156 common, 97 framework, 35 Realty NeoForge and 876
  Realty backend. Gradle reused unchanged results where available.

## Batch two verification

Baseline `7cc587fe`. All changes target the local build. No new migrations or remote
Hibernia artifacts are needed.

- **Stock recovery.** Rotate the drained and populated sets at the sweep boundary.
  A dirty shop can satisfy its recovery check. Removing a shop drops its pending work.
  A changed interval applies to the next pass so shortening it cannot make the entire
  queue due immediately. The 5,000-shop simulation still produced 5,001 scans, at most
  two in a tick and one modeled write. These are simulated operations, not server timings.
- **Realty.** Use Paper's unmodified SignCache and SignCacheTest. Group unique chunk
  loads by world per tick, query at most 64 chunks at a time and resolve each region
  once per batch on a database worker. Ignore old results after unload or database
  replacement. Profile redraws reuse the existing region snapshot. The main thread
  handles block edits. A cold or failed cache still needs an indexed synchronous
  lookup to decide whether to cancel a click. Sign registration, removal, some
  other commands and financial settlement still perform synchronous work.
- **Minecraft.** Two disposable protocol clients joined NeoForge 21.1.268. A sign
  showed the price, owner and region. The SQL log showed just one exact-position
  read from placement through repeated clicks, rename and pool replacement.
  A malformed URL left the prior backend usable. Correcting the URL switched pools.
  After confirmed chunk unload, changing the profile and returning refreshed the
  text. Unregistering the sign and separately deleting its region stopped the click
  command. Both tables ended empty.
- **Java.** The root build and release passed against disposable MariaDB 10.11.
  Treasury ran 897 tests including 11 in three previously excluded suites. Realty
  reported 31 NeoForge, 876 backend and 345 REST tests passing. Realty Explorer
  passed 274 tests. The [Paper fixture inventory](NEOFORGE-PAPER-TESTS.md)
  tracks the remaining exclusions.
- **Economy Explorer.** 2,581 Vitest checks passed with MariaDB, Redis and the
  30-day, 1,050,000-transaction scale fixture. The normal browser run passed 847
  checks. The separate REST run passed the four gated checks. The other 48 skips
  are viewport or duplicate theme/asset cases. The live Paper/Keycloak profile
  requires separate realm credentials and was outside this local run. Type checking
  and linting the changed Explorer files passed.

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

## Batch one verification

The following results update F-07, F-10 and F-15 below. The baseline is 8ca102e1.
[Paper fixture inventory](NEOFORGE-PAPER-TESTS.md) lists all 66 excluded files. Three
suites now run 70 tests. FineAccessTest separately checks four department access cases.

### Stock workload

StockScheduleTest simulates 6000 ticks with one 54-slot inventory and one offer per shop.
The old scheduler starts on a steady-state sweep boundary and spreads scans over 400 ticks.
One slot changes at tick 10 with 100 dirty signals for the same shop. The old scheduler
sees it 390 ticks later. The new one sees it on its next invocation. Rows are modeled
writes, not measured database calls. Maximum elapsed scheduler time in microseconds
includes JVM warmup and queue creation. Single-run timings are noisy.

| Shops | Old scans | New scans | Peak scans/tick old to new | Rows old to new | Max microseconds old to new |
|---|---:|---:|---:|---:|---:|
| 100 | 1500 | 100 | 1 to 1 | 1500 to 1 | 1543 to 40 |
| 1000 | 15000 | 1001 | 3 to 1 | 15000 to 1 | 170 to 125 |
| 5000 | 75000 | 5001 | 13 to 2 | 75000 to 1 | 61 to 301 |

The largest run reduced total work but increased the maximum scheduler time. Rebuilding
the recovery set still costs O(shops). This simulation excludes real inventories, display
updates, SQL latency and player load. It does not establish production tick rates.

### Two-client checks

- The disposable 21.1.268 server upgraded from V72 to V73. Before the change, a direct
  slot replacement took about 18 seconds to reach SQL and unchanged offers were rewritten
  every 20 seconds. Direct replacements can still bypass events. With the new jars a hopper
  raised stock from 16 to 19 in three writes about 0.4 seconds apart. Two subsequent
  trades in the final settlement run produced two stock statements. The count stayed flat
  through the next 20-second boundary.
- Injecting a history insert failure left a pending JSON file. Recovery inserted one row
  with that trade ID and charged the customer once. Injecting a ledger insert failure
  left 18 diamonds and both balances unchanged. Disconnecting during confirmation
  also left balances unchanged. MarketWriterIT covers restart replay, duplicate delivery
  and stale listing tokens. ElementsTransferIT races two debits against one balance.
- A further purchase credited the owner $9.50 and tax $0.50. A reverse sale credited
  the customer $4.75 after $0.25 tax. Verified the corrected gross price label in game.
  External handlers do not expose a guaranteed net quote.
- Warm 100-tick samples on this small server averaged 3.6 ms before and 3.5 ms after
  the first change. A later sample during trading averaged 4.8 ms. These are smoke checks.
  No large live world or third-party storage stress test was run.

## Independent follow-up on the second audit

The following results supersede the older findings below. Tests used Java 21 and an
isolated NeoForge 21.1.268 server. The MariaDB 10.11 test instance used UTC+05:30 and
READ COMMITTED while the application JVM used Pacific time.

| Finding | Resolution and evidence |
|---|---|
| F-01 and F-04 | The preceding merge corrections cover redirects, starting balances and authoritative registry loads. The new wallet tests also exercise a redirected deposit. |
| F-02 | Removed numeric account aliases from public wallets. Synthetic identifiers remain internal to shop resolution. Wallet tests reject those identifiers and a mismatched player debit. No ordinary-player exploit was demonstrated. Installed mods remain trusted callers. |
| F-03 | Enabled the overlapping Elements switches in the disposable config. The overlap guard logged Treasury detection. A non-operator used Treasury balance and paid the other player $1. Explicit guard overrides can reintroduce conflicts. |
| F-05 | The economy pool, REST pool and test harness apply the JVM offset on checkout. DatabaseClockIT checks both the session value and SQL time. The REST context test checks pool binding. |
| F-06 and F-13 | Kept lowercase `xxx` for numeric UTC. Realty now aligns explicit LOCAL connections and documents driver overrides. The server started with a LOCAL URL. |
| F-07 | Paid trades between the same account are rejected. A bad global account cannot become an unlimited SYSTEM shop. Previews do not create wallets. A $10 purchase reduced stock from 12 to 11, gave the seller $9.50 and posted $0.50 tax. |
| F-08 | Treasury-backed player transfers use one ledger call. An explicit failure cannot trigger compensation. Other backends can decline the new optional API. ElementsTransferIT confirmed one transaction ID on both accounts and unchanged balances after an overdraft. Tests also cover source-income tax, refunds and a failed read after commit. |
| F-09 | Starting without TreasuryAPI failed before migration. The isolated economy schema still had zero tables. With the complete release, all three mods enabled. The check compares versions and cannot distinguish builds that reuse a version. |
| F-10 | Display-only spending limits are reused for one owner within one tick. Periodic stock work is spread across ticks. Settlement and local journaling remain synchronous. Batch three spreads listing rebuilds across ticks. SQL history inserts now run on a worker. Large-server latency has not been benchmarked. |
| F-11 | Breaking a linked block immediately deactivated the server listing while both player offers stayed active. Replacing a link publishes an update for the displaced shop. That second path was reviewed in code. |
| F-12 | Staff audit uses the registered player-name resolver. The fallback requires matching cached identities and avoids a remote name lookup. Live audit showed the initial funds, payment and purchase. Offline-only completions were not tested live. |
| F-14 | Reload flushes pending writes and retains memory on failure. The regression test queues and drains notices with delayed saves. A process crash between delivery and asynchronous persistence can still replay a notice. |
| F-15 | Added release, wallet, settlement, database clock, REST configuration, Realty session and notification tests. Excluded Paper-only tests still require case-by-case review on upstream merges. |

## Follow-up on earlier merges

- In a disposable copy of the 026bb5eb release with MariaDB 10.11, a malformed shop file,
  a bad entry and a missing file preserved existing rows. Starting with an explicit empty
  player map retired both player offers and left the server offer active. Restoring the map
  and reloading reactivated both offers.
- With two clients, a $10 purchase credited the redirected government account in full.
  Removing the redirect updated both listings without a restart or reload. The next purchase
  paid the personal account $9.50 and the tax account $0.50.
- The Flyway checker accepted the V69 to V72 upgrade and rejected the historical V66 rename
  when run against d90381ab. CI now runs it against the pre-merge revision.

## Upstream merge through 026bb5eb

The previous findings below describe the earlier audit. This follow-up merges Paper through
026bb5eb and keeps the two existing Elements migrations. See [migration numbering](NEOFORGE.md#flyway-migration-numbering).
Both a fresh database and an upgrade from the previous release reached V72 with identical
V68–V72 checksums. No legacy shop data was imported.

- **Treasury and Elements.** A regular customer, the same customer as an operator, and
  that operator with an explicit LuckPerms denial bought the same $10 offer. The ledger
  and `/sales` recorded $0.50, $0 and $0.50 in tax. The shop owner was an operator throughout.
  A government admin denial blocked an operator fine. A non-operator with both fine and
  government admin permissions could issue one. Explicit-only permissions stay opt-in.
- **Business and TreasuryAPI.** Upstream changes include exact player handling, name
  displacement, key revocation, and two-step Explorer linking. A non-operator created
  a firm with a real Treasury account on MariaDB 11.7. Business production connections
  use READ COMMITTED. The MariaDB 11.7 test pool's default REPEATABLE READ produced
  stale-write errors. All 697 Business tests passed on 11.7 with READ COMMITTED and
  on the CI version (10.11) with its standard isolation. Both used the JVM's local time.
  The later pool change aligns each database session with the application JVM.
- **Realty.** Applied Paper default permissions, restored `/realty me` and `/realty tp`,
  and aligned pooled database sessions with the JVM clock. All 875 backend tests passed
  with a Pacific JVM and UTC MariaDB. A regular player could use `me`. Teleport required
  permission, and an operator reached the region lookup.
- **Wrapped and messages.** NeoForge 1.21.1 uses clickable chat pages in place of the
  Paper dialog. Tested a reminder, first and second pages, the opened timestamp and a
  player without a recap against a seeded upstream sample. An old message file receives
  new defaults in memory and keeps local overrides. Paper's dialog test remains excluded.
- **Open items.** Most commands use online players and the economy directory. Staff audit
  also checks cached profile names when the directory has no entry. The merge was tested in a
  disposable server copy. The original server installation is unchanged.

## Findings by severity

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
