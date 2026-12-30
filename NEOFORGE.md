# Building the NeoForge fork

See the [feature audit and live test evidence](NEOFORGE-AUDIT.md) for current coverage and integration hooks.
For a new server or upgrade, follow the [installation and recovery guide](NEOFORGE-DEPLOY.md).

Use JDK 21, Python 3 and Git. Set `JAVA_HOME` to the JDK, especially for Gradle 8.
Use the checked-in wrappers. On Windows substitute `.\gradlew.bat` for `sh gradlew`.
The first build needs network access for public dependencies and Minecraft tooling.

## Checkouts

Clone the three repositories into one parent directory. The submodules use SSH remotes.
The exact Elements revisions tested by CI are in [the NeoForge workflow](.github/workflows/neoforge.yml).

```sh
git clone -b neoforge --recurse-submodules git@github.com:PerennialWheat/hibernia-economy.git
git clone -b hibernia git@github.com:PerennialWheat/Elements-Vault.git
git clone -b hibernia git@github.com:PerennialWheat/Elements-Economy.git
```

For existing clones, check for local edits before running `git submodule sync --recursive`
and `git submodule update --init --recursive`. Use `-Phibernia.vaultDir=/absolute/path/to/Elements-Vault`
for a different checkout location. A standalone Realty checkout also accepts
`-Phibernia.economyDir=/absolute/path/to/hibernia-economy`.

## Build and verify

Run each wrapper to completion before starting the next. They share outputs.

```sh
cd Elements-Economy
sh gradlew :jarJar :check
cd ../hibernia-economy
sh gradlew build :hibernia-framework:test release
cd realty
sh gradlew build
```

- Elements-Economy uses Vault as a Gradle composite. Treasury runs Vault's Gradle 8 wrapper
  for the 1.21.1 API because NeoGradle and the economy Gradle 9 build use different toolchains.
  Neither needs a manual Maven Local publish. Both Elements mods ship separately from their
  respective `build/libs` directories. Use the 1.21.1 jars.
- The economy build substitutes the Framework checkout for its Maven coordinate.
  `release/` contains Treasury, Business and TreasuryAPI. The plain jars are for project
  dependencies. REST, Flyway and the economy explorer keep their original module boundaries.
- Realty resolves the economy APIs and Treasury events from source. The shared backend and
  migrations feed both `realty-neoforge/build/libs/` and `realty-web/realty-web-dist/build/libs/`.
  Deploy only the mod to Minecraft. Run the web distribution separately.
- Economy tests default to disposable MariaDB4j instances. The CI workflow provisions four
  isolated databases. Never point test JDBC variables at existing data. Realty database tests
  require Docker. Use `sh gradlew build -PskipDockerTests` in Realty to run the rest locally.
- CI builds the pinned submodules and sibling repositories. If any are private, configure a
  read-only `HIBERNIA_READ_TOKEN` with access to those repositories. The workflow does not deploy.

### Six-mod release candidate

With the committed checkouts above and Python 3.11 or newer, run this from the
economy root after verification.

```sh
python -B ops/package-release.py
```

This runs the four local wrappers sequentially to build Vault, Economy, the three
economy mods and Realty. It uses the HEAD-based development version and writes
`Hibernia-NeoForge-1.21.1-rc-g<SHA12>.zip` and its SHA-256 sidecar beside the
checkout. Use `--output DIRECTORY` for another empty destination. Existing files
are never replaced. The package includes the four config templates from the
JARs, revision manifest, checksums, license files and deployment notes. It
does not install mods, upload files or replace the full test suites above.
Use clean checkouts. Pin mismatches and tracked edits block the build, but Git
cannot establish provenance for local ignored inputs.

### Two-client smoke and tick report

Use only a disposable clone with its own database, English messages and default
currency. Set `server-ip=127.0.0.1`, enable `-Dhibernia.traceServerSql=true`
in `user_jvm_args.txt`, start via `python live_bridge.py` and connect two distinct
MCPFabric clients named `client1` and `client2`. Use a fresh log per run. Run
from the economy root with Node 22 or later.

```sh
node ops/integration/port-smoke.mjs --server ../test-copy --report smoke.json
```

The local bridge must accept an ASCII `console_inbox.txt` and write complete
stdout to `realty-live-test.log`. The runner confirms both clients saw the
server's unique marker, checks balances and Business help, then samples
balance reads. Add `--region nineb` for an existing readable plot.
`--payments` sends **two real $1 payments**. Use funded test accounts with
no fees or redirects. The runner checks that both balances return to their
starting values. A failed run may leave a transfer committed. Discard the
test database and world after testing. Never retry against live data.

The SQL guard fails on traced server-thread checkouts. The JSON report gives
MSPT percentiles over the latest 100 ticks. Provide `--baseline smoke.json`
to report the p99 change and `--max-p99 10` to fail above a chosen ceiling
(default 50 ms). Compare similar workloads on the same machine. Use
`--report-only` to analyze an existing marked log without contacting clients.
That mode measures performance only. It cannot confirm gameplay assertions.

## Rolling economy versions

The three economy mods use one release identity. NeoForge CI follows the
upstream development format `YYYY.M.RUN.ATTEMPT-dev-gSHA12`, using the UTC
build month and the checked-out commit. For pull requests this identifies
the tested merge commit. The manifest records its full SHA and jar checksums.
CI runs `python3 -B ops/package-release.py --package-built` after building all six mods on a clean runner.
It checks the pinned revisions, mod IDs, game versions and release metadata without publishing or deploying.

On PerennialWheat/hibernia-economy, keep NeoForge CI active. The fork disables
the inherited scheduled Paper CI and six automatic publishing workflows in
GitHub Actions settings across all branches. Upstream workflow files stay intact.
Recheck these settings after workflow renames or additions. Enable publishing
only after reviewing the targets and credentials.

Local `sh gradlew release` uses `YYYY.M-dev-gSHA12` from the UTC commit date
and HEAD. Uncommitted edits do not change that identity. Build from a clean
checkout for distribution. For a source archive without Git metadata, pass
the original release identity with `-Pversion=...`. The filenames, mod
descriptors and runtime versions must agree. Replace the three mods together
and remove superseded jars. Realty and both Elements mods version independently.

## Continuous verification

[NeoForge Actions](https://github.com/PerennialWheat/hibernia-economy/actions/workflows/neoforge.yml)
runs on pushes and pull requests targeting `neoforge`. Use **Run workflow** on that branch or
`gh workflow run neoforge.yml --ref neoforge -R PerennialWheat/hibernia-economy` for the full
nightly suite. Include `[full-ci]` in the tip commit message to run the same checks on push
without starting a second workflow. The schedule is 08:37 UTC. Leave the default branch on `neoforge` for scheduling.

| Check | When | Evidence |
|---|---|---|
| Pinned Java 21 builds, database tests, REST coverage, staging and deployment fixtures, six mod jars | Every run | Build log and seven-day `neoforge-reports` artifact |
| Downloadable candidate | Push, nightly and manual | Seven-day `neoforge-candidate-<sha>` with the six-mod ZIP, REST application, Treasury and Business API jars and SHA-256 checksums. Keep the three standalone jars out of the server mods folder. |
| Explorer and REST Docker images | Nightly and manual | Local runner builds from the inherited Dockerfiles. No registry login, image push or deployment. |
| Economy Explorer reusable workflow | Every run | Typecheck, lint, identity rollback, unit and SQL coverage. Knip is informational. |
| REST contract | When the committed spec changes | Breaking-change comparison with the PR base or previous push |
| Flyway and accounting | Every run | Clean and dirty upgrades, validation, money invariants, rejection canary, generated Explorer types and Wrapped SQL |
| Paper inventory | Every run | Source classification, related checks and outstanding assertions in `paper-inventory.json` |
| Live dedicated server | Every run on the EULA-enabled fork | Three headless players, private firm chat, payment and ledger checks, save, restart and reconnect |
| Extended checks | Nightly and manual | Four browser shards, shared and module-specific PIT thresholds and Realty concurrent party creation under load |

The upgrade uses the previous revision for migration changes. Otherwise it replays the latest
first-parent schema transition, so even a documentation commit exercises a real upgrade.
Only use the upgrade script on disposable databases. The npm wrapper retries a cache rename
error once with a fresh cache. Dependency errors and failed tests still fail CI.

### Reading a run before starting work

1. Check the exact SHA and event with `gh run list -w neoforge.yml`. Read the run summary first.
   It compares the port with the fork's synced `origin/main`. A sync on `main` alone does not
   trigger this workflow. Dispatch it on `neoforge` after syncing or wait for the next nightly.
2. Review incoming workflows, tests, migration numbers and platform signals. Push summaries
   also inspect each upstream merge in the pushed range for paths kept from the fork.
   An unchanged file can have a separate port. Verify it before accepting or replacing it.
3. The JVM table counts JUnit cases, skips, failures and literal Paper exclusions. A module
   with no executed tests fails. Unmatched Java test classes are leads for review, including
   abstract fixtures. The scan cannot prove equivalent coverage. Use fresh results only.
4. For failures, use `gh run view RUN_ID --log-failed` and the reports. Reproduce the affected
   suite first. The focused nightly stress rerun replaces the backend XML after the full summary.
   Review required checks before merging. Direct pushes are verified after the push.

### Mutation checks and upstream overrides

Run `.\gradlew.bat :common:pitest --rerun :treasury:pitest --rerun :business:pitest --rerun`
from the economy checkout. Let Gradle build the local Vault dependency. Each task reports
to its module's `build/reports/pitest/`. Full CI retains all three reports.

| Module | Mutated classes | Minimum mutation / line coverage |
| --- | --- | --- |
| Common | Shared logic excluding DataSourceProvider | 95% / 89% |
| Treasury | Money, TaxCycleSchedule | 95% / 95% |
| Business | DirectDebitPeriod, NameValidator | 95% / 95% |

The two focused checks measure pure JVM rules. They give no score for SQL, Minecraft
integration or the rest of those modules. Review surviving mutants and uncovered lines
before adding targets or raising a floor. Keep database suites in the regular test run.

Each economy CI run compares the recorded audit with the integrated ancestor of
`origin/main` and writes `divergences.txt`. Inspect unchanged fork overrides when the
corresponding upstream file changed. A deliberate platform replacement may be correct.
Run `python -B ops/port-check.py --ci-review` to repeat that comparison locally, or
`python -B ops/port-check.py --divergences --parity --docs` across all five checkouts
after updating the local upstream refs. See [release readiness](NEOFORGE-READINESS.md).

### Boundaries of the inherited suites

Keep the upstream JVM workflow as a reference. Its Paper builds, optional plugin classpaths,
coverage comments and PIT tasks for Treasury, Business, TreasuryAPI and ChestShop cannot run
unchanged on this build. The REST JaCoCo and Explorer
coverage gates remain separate. The reusable Explorer workflow shares both test suites with
upstream. Keep the release, registry and deployment workflows disabled on this fork.

The upstream live harness provisions Paper, Bukkit dependencies, a diagnostic plugin, Nexo
fixtures and four Paper jars. Preserve its SQL assertions and acceptance scenarios as references.
For the port, use the [two-account checks](NEOFORGE-DEPLOY.md#acceptance-checks) and
`ops/integration/port-smoke.mjs` on a disposable NeoForge server. Hosted CI uses the [headless clients](#disposable-neoforge-startup) for basic multiplayer checks.
Keep MCP clients for in-game menus, client mods and visual checks. Do not attach public pull-request jobs to a workstation or its credentials.

### Paper test inventory

From the economy root, run `python -B ops/paper-inventory.py --filter PayCommand` to find
the remaining checks for a feature. Use `--json report.json` to write the full inventory outside
the checkout or inspect the CI report artifact. `--base REVISION` checks for missing test
sources against an already merged upstream revision. CI uses the merge base with `origin/main`.
Pending changes on the mirror are reviewed separately.

The inventory counts Java annotations, not individual JUnit invocations. It scans the economy
modules, the two excluded MockBukkit helpers and the separate upstream integration harness.
The JVM table reports actual execution, including the Realty modules. A related source can cover
only part of a scenario. Check its assertions before retiring an exclusion. For example, membership
candidate tests retain inherited grants, while Bukkit defaults have different semantics.

After an upstream merge inspect `next_check`, `related` and the excluded tests' `cases` (method
and annotation line). Use `python -B ops/paper-inventory.py --filter VaultEconomyAdapter`
to locate a fixture or search by method name. Compare individual permission,
state and failure assertions. Update `GROUPS` in the inventory script when an explicit Gradle test
exclusion is added or removed. CI rejects unmapped exclusions, stale mappings and missing references.
The live categories describe the harness work required. Legacy ChestShop cases remain out of scope.
REST market tests still need equivalent Elements data. Recheck the scanner if source sets or naming
conventions change. It recognizes literal Java exclusions and conventional JUnit annotations.

### Remaining Paper fixtures after 11L

The exclusion ceilings are 8 Treasury, 10 Business and 2 TreasuryAPI files. Keep each
upstream fixture in place. CI requires at least one executed case per active annotated
Java test class in these three modules. Run `python -B ops/paper-inventory.py --filter CLASS` with
the upstream class name to locate individual source paths. When restoring a fixture,
remove its Gradle exclusion and inventory entry, lower its module ceiling and verify
the JUnit XML includes executed cases.

| Retained fixtures (omit Test suffix) | Native evidence and limits |
| --- | --- |
| Treasury VaultEconomyAdapter | ElementsAccountRouting checks redirects, collisions and seeding. RegistryWriter checks late outcomes and shutdown. Check caller attribution, post-commit balance read failure and tax failure separately when changing providers. Paper Vault's response and bank APIs differ. |
| Treasury and Business WrappedDialog | Books and commands replace Paper dialogs. Check navigation and layout in a graphical client. |
| Treasury FeatureFlagProvider | FeatureFlagRuntime covers shared flag state. Bukkit service registration and teardown have no direct equivalent. |
| Both modules’ PlaceholderExpansion, PlaceholderHook and WithoutPlaceholderApi | TreasuryPlaceholders covers native formatting. BusinessPlaceholders covers cold and stale reads, executor rejection, load failure, cache bounds and archival. PlaceholderAPI metadata, duplicate registration and cleanup are Paper-specific. |
| TreasuryStartup, TreasuryStartupFailure and BusinessStartup | Server smoke tests cover boot. ReleaseCohort and SchemaMigrator cover individual guards. Failure cleanup across the full mod lifecycle still needs fault injection. |
| Business FirmChatService and FirmChatWithoutCarbon | FirmChatPrivacy exercises NeoForge cancellation, membership expiry, selection and spy revocation. CarbonChat event routing differs. The three-player smoke checks outsider denial, private delivery and dismissal. Use graphical clients for dashboard and spy checks. |
| Business MenuCommands, FirmDashboard and FirmMenu | FirmMenuAdapter checks selection, archived firms and permission changes during async reads. Usher callbacks differ. Keep manual checks for malformed input, repeated submissions and changed permissions between opening a menu and confirming. |
| TreasuryAPI TreasuryAPIModuleSoftDepend | Disposable server startup exercises mod loading. It cannot reproduce isolated Bukkit plugin class loaders. |
| TreasuryAPI MembershipCandidates | NeoForgeMembershipCandidates covers inherited grants. Bukkit permission defaults and child propagation differ from LuckPerms. |

### Investigating integration test resets

Windows embedded tests use a shared InnoDB tablespace inside each disposable database
directory to reduce file churn. External databases keep their own settings. The harness
compares migrated seed rows before rewriting them, including changes that preserve row count.

A failed test-table truncate reports the table, SQL state and vendor error. On a lock
timeout or deadlock the harness queries up to ten visible connection IDs. A metadata
holder is specific to that table. An active transaction in the schema is only a lead.
MariaDB may disable metadata instrumentation or restrict visibility. Check the original
exception and any suppressed details. Preserve the failure and investigate before
rerunning. The harness does not retry a partially completed reset.

### Disposable NeoForge startup

Use a clean pinned checkout, Java 21, Python 3.11+ and a local Docker daemon with Linux containers.
After accepting the [Minecraft EULA](https://aka.ms/MinecraftEULA), run the following from the
economy root with an existing NeoForge 21.1.268 installation.

```sh
npm ci --prefix ops/integration/headless --ignore-scripts
python -B ops/integration/neoforge-smoke.py --build --runtime ../server --players
```

The multiplayer check uses Node 22 or newer and the REST application built by
`:treasury-rest-api:bootJar` (included with `--build`). Keep just one boot jar in
`treasury-rest-api/build/libs` when running locally. The runner starts REST on a random
loopback port after migrations with the disposable signing key and webhook dispatcher disabled.
It tests balances, private history, cross-firm denials, webhook URL rejection and authentication
before and after key rotation and revocation. It never sends a webhook.

Install the locked dependencies once and again when the lockfile changes. The uuid override keeps the offline driver's transitive dependencies on a
patched CommonJS release. For server startup alone, omit both the npm install and `--players`.

The runner reads the existing EULA file and copies only the libraries directory. With no
`--runtime`, it downloads and checks the installer and requires `MINECRAFT_EULA=true`.
GitHub uses that repository variable on this fork. Each fork needs its own acceptance.
Omit `--build` for fresh verified outputs from the same commit, as CI does.

The harness builds a temporary world, generates credentials and starts a private MariaDB 10.11
container on a dynamic loopback port. It checks the six mods, pinned WorldEdit and WorldGuard,
Treasury-backed Elements currency and shop settlement registration, Flyway versions and money
invariants. On first boot the two expected unresolved Realty defaults are allowed until the console
creates GovSecurity. The second boot must recover a scoreboard marker and the account without
reapplying migrations or logging either error. Both boots require save and shutdown evidence.
Normal exit and handled failures remove the world and database. If the host loses power, inspect
`docker ps -a --filter name=neoforge-smoke-` and the system temporary directory for leftovers.

With `--players`, only the disposable server uses offline identities. It binds a dynamic loopback
port and whitelists SmokeAda, SmokeBo and SmokeCy. All start without operator permissions. Do not copy this
configuration to a public server. The clients use the Minecraft 1.21.1 protocol, with no launcher,
MCP bridge, game account tokens or graphical session. The original installation stays untouched.

SmokeAda and SmokeBo verify login, player chat and starting balances. They check unauthorized
government account creation, self-payment, overdraft, invalid amounts and an unknown recipient.
A $12.34 payment must produce both receipts and appear in transaction history. The players create
two firms, test account isolation, deposit $75, withdraw $25 and exercise hiring, promotion,
demotion and dismissal. An employee must be unable to withdraw money or issue a firm key.

The driver checks personal and firm key issuance, listing, unauthorized management attempts,
rotation and terminal revocation. It suppresses credentials in chat diagnostics.

On fresh startup, the console temporarily grants SmokeAda operator access to create a $100
freehold and a $5 daily leasehold with WorldEdit selections. The runner removes operator access
before checking deletion permissions. SmokeAda creates a barrel shop, prices diamonds through the
owner menu and anvil, and links a chest. A world-local data pack adds the chest to the Elements
stock vault tag. This exercises the vanilla item handler and leaves modpack tags unchanged.

SmokeBo and SmokeCy open confirmation screens for the same item. The disposable MariaDB session
locks SmokeCy’s balance row. A local root session inside that container checks InnoDB lock waits
to confirm the transaction is blocked before SmokeBo attempts to buy. A hopper pushes five
diamonds into the linked chest while the debit waits. Hoppers below both inventories must remain
empty. SmokeBo must get a busy message. SmokeCy disconnects before inventory reservation.
The harness releases the lock and checks for a rollback before SmokeBo retries.
The successful $10 trade leaves one diamond with
SmokeBo and fifteen in the barrel, then five move from the linked chest into the barrel.
The sale records fifteen and the live registry must show twenty.

SmokeBo buys the freehold, rents the leasehold and extends it once. The landlord’s attempted
extension must fail. On both boots the harness checks ten transactions, twenty postings and
stable ledger IDs, balances, inventory, employment, revoked API key scopes, the sale reference,
title and lease history. After restart SmokeCy must have no diamond, and SmokeAda unlinks the
saved vault to verify the association survived. The runner assumes the shipped $10,000 starting
balance and English messages.
Run `python -B ops/paper-inventory.py --filter players.mjs` to find related upstream scenarios.

The driver acknowledges the configuration ping and teleports. It treats the modded recipe list as
opaque because the vanilla decoder reads its item data incorrectly. Coverage excludes crafting,
modded storage, LuckPerms synchronization and client rendering.

### Extended storage and crash verification

Run the same startup command with `--extended` in place of `--players` for scheduled and
manual CI coverage. CI also selects this mode when the integration harness or Treasury’s
Elements adapter or live Explorer tests change. It includes the normal three-player test and needs a Java 21
JDK with the Java Debug Interface, a temporary filesystem supporting hard links and access to
the pinned Create 6.0.10 and LuckPerms 5.4.150 downloads on Modrinth. Install the locked
Explorer dependencies, Chromium and a current production build before the extended run.

```sh
cd economy-explorer
npm ci --ignore-scripts
npx playwright install chromium --only-shell
npm run build
cd ..
```

No additional mods go into the release.

Explorer reads both sides of the in-game payment through its production account history query.
A separate copy of the stopped world checks developer app command visibility, grant approval,
decline and replay with a preview holder and a regular player. It also checks government issuance and current-access flags,
LuckPerms group changes, the Explorer membership tables and REST access loss. These flags
change only in the disposable database. The test removes the last synced group member and
checks the upstream stale-sync warning. Revoke affected keys explicitly because a stale
snapshot can leave group access usable until the next successful nonempty sync.

For the game decisions a loopback receiver verifies signed payloads, returns HTTP 503 on
the first approval and checks the retry and final database state. Only that REST process
allows the exact ephemeral test destination. The separate browser phase disables delivery
before the upstream test registers its example webhook.

The developer app Playwright suite runs against a production build of Explorer, the real REST
jar and five whitelisted NeoForge players sharing the disposable database. It uses signed local
Auth.js sessions and a temporary SERVICE key. The customer rejoins to run the exact confirmation
command shown in Chromium. The suite checks the payment against ledger postings, balances and
activity records. It does not contact a real identity provider or exercise a public gateway.

The runner copies the clean stopped fixture for each scenario. Create requires a modded client
handshake, so the Create copy uses a server-only test mod to register an actual item vault and
link the saved shop. A hopper feeds five diamonds into that vault. The barrel must refill from
fifteen to twenty, and the link must do the same work again after restart. The ordinary test
exercises the player commands separately with a tagged chest.

Two other copies use a one-time loopback debugger. It pauses the server at construction of
the settlement result after reservation, or at creation of the committed payment receipt before
delivery. The runner terminates only that disposable server, then boots it normally. Both
cases must preserve the physical delivery intent, refuse a retry and leave saved inventory
unchanged. The unpaid case must leave no debit or sale. The paid case must retain the matching
sale and both postings. It runs last because the disposable database is shared between copies.

These are controlled process exits with automatic saving disabled for the interrupted purchase.
They do not simulate a disk failure or prove that a real interrupted delivery can be replayed.
Keep manual reconciliation for ambiguous inventory state.

## Reviewing an upstream merge

Read the [behavior audit](NEOFORGE-DIVERGENCES.md) and start with
`python -B ops/port-check.py --divergences` in the economy root. It reads local Git refs
without fetching. Check for stale mirrors, unexpected branches, dirty files and mismatched
submodule or CI pins before choosing a baseline. Pending counts use `upstream/main`.
Add `--docs` to check simple relative Markdown links in working files, including untracked
guides. This skips anchors, website routes and external links. Run the Explorer docs tests
for navigation and visibility.

For permission changes run `python -B ops/check-permissions.py --base "$(git merge-base HEAD origin/main)"`.
CI checks the working sources against the merged descriptors, including the original
`ChestShop.find` grant and Realty's checked-in Paper descriptor. It distinguishes public,
operator and explicit-only defaults. It checks adjacent literal command and route annotations
with their permissions in Treasury, Business and TreasuryAPI. Dynamic checks, argument
permissions, GUI callbacks and Realty's Brigadier tree still need behavioral tests.

When adding a Treasury or Business route, classify it in the module's
`*CommandGateTableTest`. The upstream comparison cannot catch missing classifications
for new NeoForge routes. Include both suites in focused checks, for example
`sh gradlew :treasury:test --tests '*CommandGateTableTest' --tests '*Permission*'`.
Use `:business:test` for Business routes.

The source checks in `port-check.py` compare committed HEAD with its upstream merge base. They flag missing
literal command, route and permission annotations by Java file in Treasury, Business and
TreasuryAPI, and edits to just one of two matching Elements Java paths. They cannot prove
registration, permission binding, Brigadier behavior or version equivalence. A missing
checkout or failed scan returns nonzero, as do missing local link targets. Review hints
are advisory. Run `python -B ops/test_port_tools.py` to test the tools in temporary repositories.

Run `python -B ops/port-check.py --impact --parity --docs` for a combined
report across the five cached upstream refs. The summary also prints changed
Paper imports, event handlers, descriptors and command or permission call sites,
including those in otherwise shared Java and Kotlin files. The parity pass checks
simple block mapping paths and literal defaults in the three economy configs
and compares Paper permission defaults to the Java default sets. It skips YAML
list contents, block scalar bodies and computed registrations. Review flagged
differences against actual call sites. Run Realty's own Gradle checks for its
Paper descriptor and event surface.

Fetch each original repository separately. Before merging, run these from the economy root,
using the actual incoming ref for each repository.

```sh
python ops/review-upstream.py . upstream/main
python ops/review-upstream.py realty upstream/main
python ops/review-upstream.py hibernia-framework upstream/main
python ops/review-upstream.py ../Elements-Economy upstream/main
python ops/review-upstream.py ../Elements-Vault upstream/main
```

For a completed merge, run `python ops/review-upstream.py . --merge ba1c3887 --summary`
with the actual merge SHA (fork first parent, upstream second). This compares against the
fork **before** the merge and ignores later edits. The summary singles out incoming paths
where the result kept the first parent, including a unique byte-identical relocation when
available. Omit `--summary` to see every path. Inspect partial edits separately. The older
`UPSTREAM --base PREVIOUS_UPSTREAM_SHA` form looks for that exact second parent on the
current first-parent history and falls back to current differences if unmatched.
A conflict-free merge cannot establish gameplay parity.

1. Keep platform-independent changes in their original modules. Resolve Java 21 compatibility,
   database resource loading and NeoForge dependency differences there with small patches.
2. Compare Paper commands, permissions, events, messages and adapters with NeoForge counterparts.
   Check explicit source exclusions and test exclusions in each build script. New tests compile
   by default. Legacy ChestShop stays outside the build.
3. Review the portable files in `realty/realty-neoforge/shared-sources.txt` for newly added
   Paper imports. Review any new creator-hosted dependency and add a local substitution before using it.
   Recheck the combined builds after bumping upstream module versions.
4. Keep Elements changes in `src/` and the version-neutral `versions/common/`. Leave generated
   variants and their version declarations alone. Update CI pins when the forks change.
5. Push verified submodule commits on their fork branches first. Resolve parent gitlinks to
   those revisions and rerun the complete build sequence before publishing the parent.

## Elements accounts and shop reloads

Treasury, Business and TreasuryAPI must all be installed with the same release version.
Treasury checks this before migrating. Deploy the pinned Elements Vault and Elements Economy
builds together. Their versions are independent of the three economy mods.

Treasury always owns the overlapping wallet commands and starting balances when installed.
Neither disabling the Elements overlap guard nor forcing on `treasury_commands` overrides
this rule. Distinct Elements subcommands remain available. Install the matching Vault and
Economy commits pinned in CI. See [auction recovery](NEOFORGE-DEPLOY.md#auction-recovery).

The public Treasury currency exposes player wallets only. Named account aliases and synthetic
shop identities cannot be used as wallets. Keep using Treasury account commands for business
and government accounts. Elements transfers between Treasury wallets use one ledger transaction.
Only deposits explicitly identified as plugin income enter source-income tax processing.
Shop settlement uses its own sales tax rules. An invalid server economy account blocks paid
trades. Leave both global account settings at their defaults to use SYSTEM.

Default player wallets follow Treasury government redirects. A broken redirect or a government
name collision blocks fallback to a personal wallet. Reads do not seed accounts. The first
write uses the Treasury ledger's starting balance rules. Shop listings pick up redirect changes
through a queued refresh when the redirect cache changes.

## Public market reads and events

Explorer and REST list active, visible offers with live account and firm references.
An ownerless admin listing may still appear. A multi-item container can contribute
several rows. Public counts measure offers. The REST in-stock filter requires a whole
batch for finite stock and the buy list compares price per item. Explorer checks
the shop's remaining space when the customer sells. A server shop may have finite
limits on either side. A null count on that side means unlimited for a server
listing and unknown for a player listing. A linked government account still
funds payouts. The next registry refresh updates the server flag on older listings.
Historical sales remain available after a shop closes or an owner is archived.
Cached totals may lag a change.

For Elements purchase observers use `ShopSaleEvent.Post` with API events enabled.
Filter on `sale().customerBought()` for purchases and deduplicate by `sale().tradeId()`.
Do not count both this event and Treasury's `ChestShopSaleBusEvent` for the same trade.
A throwing listener can prevent later listeners on that particular bus post from running.
The mod logs the failure and continues the remaining receipt and delivery steps.
The pre-trade event remains cancellable. There is no durable event replay guarantee.

See the [Realty adapter guide](realty/realty-neoforge/README.md#region-creation-offers-and-events)
for selection requirements, offer disambiguation and the NeoForge event contracts.

## Shop stock and sale delivery

Deploy Treasury with the paired Elements Vault and Elements Economy revisions
pinned in [NeoForge CI](.github/workflows/neoforge.yml). Rebuild all three together even if the jar filenames are unchanged.
When an external provider such as Treasury is primary, Elements skips the
operator setup prompt. No currency preference is written by this check.

New vanilla chest, trapped chest, barrel and shulker shops store their shop ID
in NeoForge block entity data. Back up both the world and Elements data together.
If a container or either chest half loses its marker, trades close immediately
and Treasury suspends the listing on refresh. Restore the original block entity
data or remove the old shop and register the replacement after verifying ownership.
Do not copy markers to unrelated inventory. A clone including block data carries
the same marker. New shops on blocks tagged
`elements_economy:bindable_containers` also use markers. The default additions
are Sophisticated Storage regular and gold barrels. Check marker persistence
through restart and upgrades before adding other blocks. This tag does not
grant shop creation permissions.

New stock vault links store a separate controller ID. If the original vault
is missing, its overflow is unavailable. Verify the inventory and ownership
before using /shop vault remove on the controller, /shop vault link and then
/shop vault add at each shop. Relinking during a payment can require manual
review. Legacy vaults still use position and owner until the owner selects
the verified original with /shop vault link. Legacy shops require removal
and recreation for binding. No automatic backfill is performed.

V73 adds nullable identifiers for
sale retries and listing updates. Back up before upgrading. The migration does no backfill.

Trades, refills, guarded hopper inserts, tracked menu closes and chunk loads queue a
stock refresh. A linked vault contributes to available stock when overflow sales are on.
A guarded insertion or menu close triggers one follow-up after 40 quiet ticks
for network buffers that drain later. The registry shows local inventory and
linked stock vaults, excluding items already exported to an ME cell. Storage
upgrades with slot limits above 64 use simulated insertion to estimate room.
Elements coalesces chunk loads, guarded inserts, menu closes and direct vanilla
`/item replace block` and `/item modify block` hints by shop ID. They share a
FIFO queue with up to 32 notifications per tick and a soft 1 ms budget.
Collection has a separate soft 0.5 ms budget. Per tick it can process up to
128 changed locations, 32 chunks, 32 shared vaults and 128 delayed checks.
Each pending source gets a turn. A single chunk or vault can fan out to many shops.
Trade events remain synchronous. Linked shops check vault chunk availability
over 40 ticks without reading slots or loading chunks. Vault restocks run
across the configured interval and displays refresh across 20 ticks.
Sign-only displays stop at the first tradable offer. Display work requires
a player in the same dimension within the server view distance plus two
chunks on each axis. Leaving that area removes display entities on their
next turn. Hoppers and stock synchronization continue in force-loaded
chunks. A hidden preview is suppressed when the client starts tracking
its item display. The shop sign remains visible.

For dense hopper markets, profile with the server-wide `[player_shops]` switches
`item_display` and `sign` in `config/elements_economy/features.toml`. Restart
after changing them. Turning off item previews globally keeps signs available.
The fork sends [vanilla display packets](NEOFORGE-READINESS.md#packet-only-shop-displays)
without adding entities to the world. Hoppers no longer search them. Mods
that use entity selectors or tracking events should use the Elements shop
registry instead. Update Elements Economy and Vault together with Treasury
so the initial preference lookup can finish before previews appear.
No client mod is required for these displays.

Treasury reads up to 32 dirty shops per tick with a soft 2 ms budget shared
with rebuilds. One slow read can exceed the budget. Rebuilds always get at
least one entry when pending. Recovery scans keep their separate cadence.
The default `elements.stock-recovery-seconds` is 300 (20 to 86400).
A 60-second interval worked well for 400 loaded single-offer shops in the Batch 6C
test. Measure tick time with your own inventories before shortening the interval.
Nested commands, direct data edits and mods bypassing the guarded inventory
can take a sweep to appear. Unloaded shops retain the last observation until
loaded. A loaded shop counts only accessible vault stock. Registry updates
are asynchronous. Replacing a queued value keeps its position. Changes
arriving during a successful write go to the back. After the first batch
of 64, the writer can start up to three more full batches if no sale is
waiting and less than 8 ms have elapsed. A slow query may exceed this
budget. Inspect the backlog with `/shop deliveries status`. The oldest pending stock
age measures time waiting in the writer, including retries. Replacing a
pending value retains its age until its turn completes. This excludes time
in the inventory notification queue and downstream caches.

The Registry line counts distinct shops with a current listing write awaiting
completion, including completion callbacks waiting for the server thread.
Its age starts at submission. Superseded revisions do not count. Shops still
awaiting a rebuild, refresh retries, pending removals and removal retries
are separate. Zero pending stock updates alone does not mean new shops are
searchable. During sustained automation compare these counters with physical
stock and the directory, since changes can still be waiting for a refresh.

If a loaded container position is vanilla air, Treasury suspends the listing
at the next refresh. This includes either half of a double chest. The shop,
offers and till stay in Elements. The listing can return once all recorded
positions are loaded and have block entity states. This checks presence only.
It cannot verify that a replacement is the original inventory. Unloaded
chunks and missing capabilities alone never prove removal. Plain server
links and legacy admin shops without a creation timestamp are exempt.
On a fresh registry, previously unseen container listings wait for a loaded
observation. Inactive listings stay inactive across unloaded restarts.

Only changed stock snapshots enter the background writer, up to 64 offers per statement.
Menus can show `...` for a pending balance and zero sell capacity until the shop's
spending limit arrives. Other backends retain their synchronous defaults. The final
trade still checks live funds and inventory. A server shop with an unresolved account
write refuses paid trades. Retry the assignment or clear after checking the database.
An unsuccessful mapping lookup must never select the default account.

For paid trades the payment, any required sales tax and the sale row commit
in one MariaDB transaction. A failed required tax posting stops the trade before
the inventory handoff. Tax notices and cycle reporting follow commit. World saves
remain independent of MariaDB. Free trades have no ledger posting.

Keep `config/treasury/pending-sales` persistent for free sales and post-trade
stock updates. The writer retries database failures and replays files at startup.
A crash before journaling can lose a free sale or leave displayed stock stale.
Replay never moves money or items. An older receipt can fill in missing tax
metadata only when the corresponding ledger credit confirms the amount. Inspect
retained unreadable files and warnings. Notifications are best effort.

At startup and on `/economy reload`, Treasury retires missing positions only for known
NeoForge dimensions after a complete player shop load. Ownerless rows also require a complete
server shop load because admin containers share the player store. For file storage, keep
an explicit empty map (`{}`) when removing the last shop offline. Missing or unreadable
files cannot authorize a sweep. Deploy Elements Economy and Vault together with Treasury.

### Queue limits and SQL regression testing

Firm chat reserves a private message before doing any database work. A single
reader processes messages in order with room for 64 waiting messages. A full
queue or failed membership lookup rejects the send privately. Delivery requires
the same channel selection and a current roster entry or proprietor match.
Spies must still be watching the firm and hold permission at delivery. A channel
change or disconnect can discard a pending message. This queue is separate
from the financial workers.

Realty resolves group account names on its database pool. For redraws the
game thread applies WorldGuard changes and blocks captures of that region
until removal of the previous preview finishes. If deletion fails, check the
warning in the server log and recapture the preview.

Use the bundled Treasury commands. Keep the Elements overlap guard enabled.
Elements providers may opt into authoritative async balances separately from
display previews. Previews run on a single independent reader. The market
worker resolves wallet routes and starting balances in order. Two ledger workers
can commit disjoint personal transfers concurrently. Shared player UUIDs wait
before resolution and overlapping ledger IDs wait before commit. Independent
payments can complete out of order. Redirected transfers, authoritative balances,
inventory settlement, registry submissions and recovery commands run exclusively
with respect to these transfers. This ordering applies to the asynchronous
Elements bridge. Other Treasury callers still use ledger transaction locks.
Each of the financial and preview queues admits 128 interactive operations
including results waiting for game-thread dispatch. A queued request older than five seconds is rejected when dequeued.
An active database operation can take longer. Never repeat a payment until
its outcome is known. The limits do not discard receipt or registry maintenance.

Shutdown closes admission and gives the market workers a shared ten-second
deadline. Queued interactive requests can be refused before execution. If a
payment is still running at timeout, the database may still commit it. Check
the logged transfer reference or pending delivery against the ledger before
retrying. A timed-out shutdown keeps the session marker for crash review.

On a disposable server set `-Dhibernia.traceServerSql=true` on its own line in
`user_jvm_args.txt` before launching. Capture full console output including Java
logging. Issue `say B6_SQL_BEGIN`, join with two players, exercise the affected
commands and shops, verify the results, wait for callbacks and issue
`say B6_SQL_END`. Use one window per log. From the economy root run

```powershell
node .github/scripts/check-server-sql.mjs ../server/realty-live-test.log ../server/user_jvm_args.txt
```

The check fails on a traced checkout or a missing test window. It cannot verify
that the running JVM used the supplied file. As a positive control, use a separate
run with a known synchronous Treasury balance read. CI tests the checker and
worker behavior. It does not launch Minecraft. See [the audit](NEOFORGE-AUDIT.md)
for paths outside the shared data sources and intentionally synchronous work.

### Interrupted financial operations

Keep `config/treasury/pending-deliveries` on persistent storage alongside the world
and include it in backups. The market worker writes an intent before asking the
game thread to reserve items. It waits up to two seconds for inventory validation
while holding the payment transaction open. A busy shop or customer must retry later.
A stalled database can delay other trades on the same queue.

On startup Treasury checks the payment key, sale ID and tax key. A server or admin
purchase with an explicitly read-only reservation is archived automatically when
all three are absent. No money or items move. Older files have no such proof.
Other unresolved UUID files block paid trades for that customer and shop. Unreadable
state suspends paid trades. Do not delete the journal to clear a warning.

### Operator review

These player commands require operator level 4 and `treasury.admin.deliveries`
(default OP). Use `/shop deliveries` or `/shop deliveries list <page>` to see
up to five IDs per page. Only files loaded on startup can be resolved. A new
interruption in the current session requires a clean restart before review.

Use `/shop deliveries status` during an incident. It reads in-memory counters without
waiting for a worker or checking out a database connection. Payment and preview counts
include queued work, running work and results awaiting dispatch. Admission refusals
accumulate since startup. Pending stock counts distinct coalesced updates. Retry flags
indicate a scheduled retry. The pool line shows active and idle Treasury connections
and threads waiting to borrow one. Compare multiple samples and check the server log
before drawing conclusions about a stuck payment.

1. Back up the world, shop storage, database and journal. Keep affected shops
   closed during reconciliation. Inspect with `/shop deliveries inspect <uuid>`.
   Substitute the trade UUID for `<trade>` to check the payment and tax separately.

   ```sql
   SELECT txn_id, total_price, tax_amount, shop_stock
   FROM chestshop_sale
   WHERE elements_trade_id = UNHEX(REPLACE('<trade>', '-', ''));
   SELECT txn_id, message FROM ledger_txns
   WHERE client_dedup_key IN (
     UNHEX(SHA2(CONCAT('chestshop:settle:', '<trade>'), 256)),
     UNHEX(SHA2(CONCAT('chestshop:tax:', '<trade>'), 256))
   );
   ```

2. Compare saved customer inventory and shop stock, including linked storage,
   with the intent and postings. For `paid`, the sale must reference the payment,
   the credit must match the price and any tax debit must agree with the sale.
   For `unpaid`, payment, sale and tax must all be absent. A disagreement blocks
   resolution. Check older trades for tax that was due but never posted.
3. Correct only verified discrepancies and record the correction under the UUID.
   Then use `/shop deliveries resolve <uuid> paid reconciled` or substitute
   `unpaid` for a verified unpaid trade. The command rechecks the state, archives
   the intent under `reviewed/` with the operator UUID and releases the hold.
   It never refunds, recharges or moves items.

The daily `applied-YYYY-MM-DD.jsonl` files record game-thread application.
Normal rotation retains the current and previous UTC dates. After an abrupt
exit, startup preserves the retained files in `pending-deliveries/crash-review/`
and warns operators. These files can include earlier, fully saved trades.
Compare timestamps near the crash with player and world saves even if the
pending list is empty. Archive reviewed folders outside `crash-review/` while
stopped. No file proves the inventory was saved. Never replay a journal blindly.

For an asynchronous player transfer with an unknown outcome, check
`ledger_txns.client_dedup_key = UNHEX('<reference>')` using the logged reference
before retrying. A new API call requests a new payment.

## Database locking reads

MariaDB [changed the default in 11.6.2](https://mariadb.com/docs/release-notes/community-server/old-releases/11.6/11.6.2).
Hibernia expects a locking read to see the latest committed row after waiting,
even when a transaction has an earlier snapshot. On MariaDB 11.6.2 and newer
the shared economy pool sets session `innodb_snapshot_isolation=OFF` alongside
its time zone. This preserves the existing JDBC isolation levels, including
Business READ COMMITTED. The global setting and separate Realty and Explorer
pools are untouched. Older servers ignore the versioned SQL clause.

When testing a second database with the same build, force each affected Gradle
test task with `--rerun`. Changing a JDBC environment variable alone can reuse
the previous result.

## Database clocks

Explorer integration fixtures disable the shared response cache. Set
`RATE_LIMIT_TEST_REDIS_URL` to an isolated Redis instance for the rate-limit test.
Explorer integration checks use UTC for both Node and MariaDB. Mixed offsets can shift
statement, rollup and reporting windows. Prefer UTC across Explorer, the database and JVMs
for a new installation. Review existing timestamp conventions before changing a live system.

Set the same JVM time zone for all economy and REST processes that share a database.
Pooled connections align SQL time to the current JVM offset on checkout, including after
daylight saving transitions. Realty also aligns explicit `connectionTimeZone=LOCAL` URLs.
A non-LOCAL zone or an explicit `forceConnectionTimeZoneToSession` option delegates this
choice to the driver in Realty. No historical timestamps are rewritten.

## Flyway migration numbering

NeoForge CI compares migrations with the previous revision. Run
`node economy-flyway/scripts/check-migrations.mjs <pre-merge-commit>` before pushing a merge.


This fork and Paper share the economy migrations through V67. NeoForge databases already
use V68 for multi-offer shops and V69 for Elements server accounts. Keep their filenames
and checksums intact. The incoming Paper migrations V68 (Wrapped), V69 (name claims)
and V70 (Explorer link username) are V70, V71 and V72 here, in that order. V73 is reserved
for NeoForge market delivery. Paper V71 (ledger append-only guard) and V72 (tax side
table) are V74 and V75 on NeoForge. Both flags start disabled.

| Paper | NeoForge | Change |
| --- | --- | --- |
| V73 | V76 | Government key access check (off by default) |
| V74 | V77 | External announcement cursor and flag (off by default) |
| V75 | V78 | Wrapped read permission |
| V76 | V79 | Explorer firm role management permission |
| V77 | V80 | Key owner relationship check (off by default) |
| V78 | V81 | Business Wrapped and feature flag (off by default) |
| V79 | V82 | Developer apps, grants and API activity (off by default) |

For [developer apps](wiki/developer-apps.md), apply V82 before granting preview access.
The `treasury.developer_apps` and `treasury.api_activity_log` flags start disabled.
The first flag opens the feature to all players. While it is off, Explorer's
`apps.preview` permission controls access. The NeoForge server refreshes the
`/treasuryapi apps` command tree shortly after login and every 20 seconds.
List pending requests there, then use `/treasuryapi apps confirm <grantId>` or
`/treasuryapi apps decline <grantId>`. Check the requested account and limits before confirming.
The service rechecks access during the decision.

Upgrade the database and Explorer together. Explorer checks the V79 Flyway
entry when deciding whether firm role management has been provisioned.
Keep Treasury and the REST API on the same revision before enabling either
key check. External announcements start at the newest ledger transaction
when enabled for the first time. They do not replay historical transfers.

For each subsequent merge, compare incoming SQL by filename and content against the
last merged upstream revision. Assign the next free consecutive fork version to each
new script in upstream order, update test resource references, and verify a fresh
database and an upgrade from the prior fork release. Never renumber an applied file.
Do not run the Paper migration chain against an upgraded NeoForge database.

## Player screens on 1.21.1

Treasury bundles the shared Framework menus used by Business and Realty. Upgrade the three
mods together. The [Realty player screens](realty/realty-neoforge/README.md#player-screens)
use the vanilla chest and anvil interfaces. The Business firm menus use the same chest controls.

With a seeded edition and the `treasury.wrapped` flag enabled, `/treasury wrapped` displays a
private virtual lectern. Page turns stay in memory. The vanilla **Take Book** button closes
the reader without producing an item. Use `/treasury wrapped 1` for clickable chat pages.
Long editions that exceed the reader limits also use chat. Page numbers in chat count the
original screens, which can span several book pages.

`/tax status` lists Business under weekly and Realty under daily. Registration reports
participants and leaves tax calculations and scheduling unchanged.

## Shop discovery and balance placeholders

Vanilla inventory titles use plain text for readability. The /find screen retains the
server's translated labels. If the server has no `compass` command, the two stock
`find.yml` actions fall back to coordinates on the left and item preview on the right.
Existing custom commands still run as the player. A blank right-click action opens preview.

NeoForge integrations can call `Treasury.placeholders().onRequest(uuid, "balance")` or
`"balance_commas"`, and `Business.placeholders().onRequest("firm_balance_Acme")`.
These are Java methods for in-process mods. Bukkit PlaceholderAPI strings in third-party
scoreboards require an adapter. The firm resolver keeps up to 500 entries for 30 seconds.
A cold server-thread request returns an empty string and queues a load. Stale entries remain
visible during refresh. Unknown or archived names resolve to null once loaded.
