# Realty — NeoForge port

Standalone NeoForge 21.1.268 (Minecraft 1.21.1, Java 21) port of Realty. It wraps WorldGuard
regions with freehold/leasehold contracts, fixed-price sales, rentals, offers, auctions and agents,
stores everything in MariaDB via the platform-neutral Realty backend, and moves money through
Treasury.

## Build

Requirements: JDK 21 (the build uses a Java 21 toolchain and `--release 21`), network access to
Maven Central, the NeoForged Maven and cursemaven (the WorldGuard/WorldEdit compileOnly artifacts
are normally already in the Gradle cache).

```powershell
cd realty-neoforge
.\gradlew.bat build          # compiles + builds the shadow jar
# output: build/libs/realty-1.0.0-neoforge.jar
```

The wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper`) is copied from the monorepo root
(Gradle 9.9.4). The plain unshaded `jar` task is disabled so only the shadow jar is produced.

Bundled and relocated under `io.github.md5sha256.realty.shaded.*` in the shadow jar:
`org.apache.ibatis`, `org.mybatis`, `org.mariadb`, `org.spongepowered`, `org.yaml.snakeyaml`,
`io.leangen.geantyref`, `org.jetbrains.annotations`, `org.intellij.lang`, `com.fasterxml.jackson`,
`net.kyori.option`. NeoForge/Minecraft platform jars and Google/SLF4J/Log4j classes are not
bundled. `META-INF/services` entries (including `java.sql.Driver`) are merged and rewritten to the
relocated driver. All class files are Java 21 (major version 65).

`libs/treasury-api-3.0.0-SNAPSHOT.jar` and `libs/business-api-4.0.0-SNAPSHOT.jar` are snapshots of
the monorepo's API modules used as `compileOnly` dependencies; at runtime those classes come from
the installed Treasury and Business mods.

## Installation and configuration

Drop `build/libs/realty-1.0.0-neoforge.jar` into the server's `mods/` directory next to Treasury,
WorldGuard, WorldEdit (and optionally Business and LuckPerms). `META-INF/neoforge.mods.toml`
declares `treasury` as required and `business`, `worldguard`, `worldedit`, `luckperms` as optional
soft dependencies.

On first start Realty creates `config/realty/config.yml` from the bundled template and copies the
25 backend SQL migrations from the jar into `config/realty/migrations/` (existing files are left
alone). It then migrates the MariaDB schema (`schema_version` table, migrations V1–V25) and starts
the backend.

```yaml
database:
  host: 127.0.0.1
  port: 3306
  database: treasury
  username: treasury
  password: CHANGE_ME       # placeholder: Realty refuses to start until this is set
  url: ""                   # optional full override, e.g. mariadb://127.0.0.1:3306/treasury?connectionTimeZone=LOCAL
defaults:
  freehold-authority: "gov:DCGovernment"   # falls back to the creating player if unresolved
  leasehold-landlord: "gov:DCGovernment"   # falls back to the creating player if unresolved
  leasehold-price: 1000.0
  leasehold-duration-seconds: 2592000
  max-renewals: -1                         # -1 = unlimited
  offer-payment-duration-seconds: 86400
holding:
  enabled: true                            # Treasury SYSTEM holding account for offers/auctions
auction:
  bid-duration-seconds: 604800
  payment-duration-seconds: 259200
  default-min-bid: 100.0
  default-min-step: 10.0
regions:
  fallback-box-size: 10                    # cube used by /realty create when no WorldEdit selection
settlement:
  sweep-interval-ticks: 200                # background settlement sweep; 0 disables it
```

The shipped template and the `RealtyConfig` fallback use the placeholder `CHANGE_ME` (never a real
password). Startup fails with a clear `SEVERE` log message and commands report that the backend is
unavailable while the password is `CHANGE_ME`, `password` or blank; fix `config/realty/config.yml`
and restart (or run `/realty reload` to retry startup).

**JDBC URL / time zone:** when `database.url` is empty, `MariaDatabase` builds
`mariadb://<host>:<port>/<database>` and appends `connectionTimeZone=LOCAL` only. The upstream
`forceConnectionTimeZoneToSession=true` is deliberately omitted because it makes the MariaDB driver
issue `SET time_zone='<JVM zone name>'`, which fails with `Unknown or incorrect time zone:
'America/Los_Angeles'` on MariaDB servers without loaded named time zone tables. With
`connectionTimeZone=LOCAL` alone the driver interprets timestamps in the JVM zone and leaves the
session on the database server's SYSTEM zone (which matches on the test server). An explicit
`connectionTimeZone=` in `database.url` is left untouched.

## Layout

- `src/main/java/io/github/md5sha256/realty/{api,database,fees}` — copied from
  `realty/realty-backend-api` and `realty/realty-backend` (package names unchanged). Java 25-only
  unnamed pattern variables (`_`) in `Party`, `SaleFeeResolver` were given names; `PartyType` no
  longer depends on the Paper-side `PartyName`; `MariaSchemaMigrator` reads migrations from the
  filesystem directory first and falls back to the jar's `sql/migrations/`; `MariaDatabase` has the
  JDBC URL fix above.
- `src/main/java/io/github/md5sha256/realty/party`, `.../economy` — adapted from `realty-paper`'s
  platform-neutral economy/party classes (`AccountProblem`, `PartyType`, `TreasuryAccountKinds`,
  `EconomyProvider`, `PaymentResult`, `PartyWallets`, `TreasuryEconomyProvider`, `HoldingAccount`,
  `TreasuryHoldingAccount`). Vault/Paper-only pieces were removed.
- `src/main/java/io/github/md5sha256/realty/Realty.java` — `@Mod("realty")` entry point: config,
  migrations, `MariaDatabase`, `RealtyBackendImpl`, `EconomyService`, static `backend()` / `api()`,
  optional-mod logging, server lifecycle hooks.
- `src/main/java/io/github/md5sha256/realty/neoforge/` — NeoForge glue:
  `TreasuryBridge` (reflective `io.paradaux.treasury.Treasury.api()`), `BusinessBridge` (reflective
  `io.paradaux.business.Business.api()`, only loaded when Business is present), `PartyNames`,
  `ActorContextFactory`, `Permissions`, `WorldGuardBridge`, `WorldEditBridge`, `RegionOps`,
  `EconomyService`, `Sweeper`, `RealtyCommands`.
- `src/main/resources/sql/migrations/` — the 25 migration SQL files bundled in the jar (synced with
  Realty 2.7.0, including V25 titleholder/buyer parties).
- `src/main/resources/config.yml` — config template.
- `src/main/resources/META-INF/neoforge.mods.toml` — mod metadata and dependencies.

## Implemented

- **Backend**: full copied backend (`RealtyBackendImpl`, MyBatis mappers, migrations, fees, levies
  API) on MariaDB. World IDs follow the Business/TreasuryAPI convention
  `UUID.nameUUIDFromBytes("elements_economy:dimension:" + dimension.location())`; loaded worlds are
  projected into `RealtyWorld` on server start.
- **Static API**: `Realty.backend()` returns the live `RealtyBackend` (used reflectively by
  Business's `RealtyRegionValidator`), `Realty.api()` is an alias; `Realty.version()`.
- **Economy (Treasury)**: Treasury API is reached reflectively and used through `TreasuryApi`;
  `PartyWallets` maps personal/account/group parties to Treasury accounts; `TreasuryEconomyProvider`
  performs ledger transfers; Realty's SYSTEM holding account is created/checked for offers and
  auctions; sale payouts and refunds are claimed and paid from the holding account.
- **WorldGuard/WorldEdit**: region lookup (by id across loaded worlds or at the player's position),
  cuboid creation from the player's WorldEdit selection (fallback cube of `regions.fallback-box-size`
  when WorldEdit is absent or has no selection), removal, owner/member sync on buy/rent/unrent/
  finalized offers/auctions/titleholder changes, child landlord updates on sale. All WorldGuard and
  WorldEdit classes are isolated in bridge classes that are only touched when the respective mod is
  loaded; without WorldGuard the mod still starts, logs a clear warning, and DB-only commands work.
- **Commands** (`/realty`, Brigadier):
  - `help`, `version`, `reload`
  - `info [region]`, `list [owned|authority|landlord|rented] [page]`, `search <query>`,
    `history <region> [page]`
  - `create freehold <id> [price] [authority]`,
    `create leasehold <id> [price] [duration] [maxRenewals] [landlord]`
  - `register freehold <id> [price] [authority]`,
    `register leasehold <id> [price] [duration] [maxRenewals] [landlord]`
  - `delete <id> [includeworldguard]` (removes the Realty registration; `includeworldguard=true`
    also removes the WorldGuard region)
  - `add <player|group:name> [region]`, `remove <player|group:name> [region]` (WorldGuard members;
    region owner/tenant or operator)
  - `transfer <player> [region]` (transfers freehold title and clears the price)
  - `set price|rent <id> <amount>`, `set duration <id> <duration>`,
    `set max-renewals|maxextensions <id> <count>`, `set tenant <id> <player|none>`,
    `set authority <id> <party>`, `set titleholder <id> <player|none>`, `set landlord <id> <party>`
  - `unset price|rent <id>`
  - `buy [region]`, `rent [region]`, `unrent [region]`, `extend [region]`
  - `offer send <price> <region>`, `offer accept <player> <region>`,
    `offer reject <player> <region>`, `offer withdraw [region]`, `offer pay <amount> [region]`,
    `offer toggle <true|false> [region]`, `offer list [region]`
  - `auction create <region> [bidDuration] [paymentDuration] [minBid] [minStep]`,
    `auction bid <amount> [region]`, `auction paybid <amount> [region]`, `auction cancel [region]`,
    `auction list`, `auction info [region]`
  - `agent invite <region> <player>`, `agent accept [region]`, `agent reject [region]`,
    `agent withdraw <region> <player>`, `agent remove <region> <player>`
  - `teleport <region>`
  - Durations accept `s`/`m`/`h`/`d`/`w` suffixes (compound allowed, e.g. `1d12h`) or plain seconds.
  - Party arguments accept player names, `plr:<name>`, `gov:<name>`, `bus:<name>`, `group:<name>`,
    `#<accountId>` or `gov:#<id>`/`bus:#<id>`/`sys:#<id>`.
- **Payments**: buy pays seller proceeds + fee lines (reversing and rolling back on failure); rent,
  unrent refund and extend pay/refund between tenant and landlord with backend rollback on failure;
  offer/auction instalments round to cents, pay into the holding account (or the seller for
  old-rules payments), confirm, finalize the transfer, sync WorldGuard and pay out due lines.
- **Settlement sweep** (`Sweeper`, background daemon thread, default every 200 ticks): ends expired
  auction bidding windows, expires bid/offer payments, finalizes fully-paid pending sales, expires
  leaseholds, refunds terminated leaseholds, pays due payouts/refunds. WorldGuard changes are
  dispatched onto the server thread.
- **Permissions**: operators (permission level 2+, includes console) pass every check and get the
  admin bypass (`ActorContext.bypass`, conflict-of-interest bypass). Admin-only commands:
  `reload`, `create`, `register`, `delete`/`remove`, `set authority`. Other actions are authorised
  by the backend using `ActorContext` built from Treasury account authorizers/members (a player
  always manages/reassigns themself; account authorizers manage and reassign; account members
  manage; group accounts are reassigned/managed by their account authorizers).

## Known gaps / limitations

- **No LuckPerms-specific permission nodes**: admin checks use `CommandSourceStack.hasPermission(2)`
  (op / LuckPerms-managed op level); the `realty.command.*` / `realty.bypass.*` nodes are not
  individually evaluated. Group management via LuckPerms membership is not implemented, and there is
  no `/realty group map` command (group parties only work if already mapped in the `Party` table).
- **No Paper-only features**: region flags/profiles, signs, tags, fees commands, levies config
  (levy catalog is empty, so no levies are charged), leasehold modifications/termination-with-notice,
  subregion commands, renames, schematics, cleanup commands, dialogs/GUIs, property tax, player
  notifications, PlaceholderAPI/chat adapters, REST/query service, and bidder bans for unpaid
  auctions are not ported.
- **Realty 2.7.0 party features in the backend but not yet exposed by NeoForge commands**: the
  copied backend/API and V25 migration support account/group titleholders, buying/bidding/offering
  as a party (`--as`), plot access entries and firm-closure succession. The NeoForge commands still
  run personal buy/bid/offer/payment flows and restrict `set titleholder` to players; `/realty sync`
  and the `access` command group, account-holder property tax and party notifications are not ported
  yet. Existing data and personal flows remain compatible.
- **Synchronous commands**: command handlers run on the server thread and call MariaDB/Treasury
  inline; fine for a test server but heavy load will cause tick stalls. The settlement sweep runs
  off-thread.
- **Sweep notifications**: expired auctions/payments/leases are logged and settled; players are not
  proactively notified, and a winning bidder simply pays with `/realty auction paybid`.
- **`delete`** is a raw admin delete (`deleteRegion`) that removes the Realty registration (and the
  WorldGuard region only with `includeworldguard=true`); it does not refuse occupied leaseholds the
  way `deleteVacantLeasehold` does.
- **`search`** filters `getAllRegionsWithState()` by region id and placeholder values instead of
  using the backend `SearchMapper` (which is not exposed on `RealtyBackend`).
- **`agent list`** is not implemented (no backend listing API for sanctioned auctioneers/invites).
- **Teleport** scans blocks from the region's top down for a safe spot and may synchronously load
  chunks; if no safe spot is found it uses the clamped current Y.
- **Holding account**: if Treasury's SYSTEM holding account cannot be created/checked, offer
  acceptance/instalments report an honest "holding account unavailable" error; direct buy/rent still
  work.
- **Config reload**: `/realty reload` reloads `config.yml` values (defaults, offer duration,
  holding flag, auction defaults, sweep interval is read at server start) and retries backend
  startup if it failed; database connection changes need a restart.
- **Fees**: there are no commands to set player fees, so quotes normally have no fees; the payment
  code still handles fee lines returned by the backend.

## Verification done

- `.\gradlew.bat build` succeeds with JDK 21; `build/libs/realty-1.0.0-neoforge.jar` (~4.3 MB) has
  `META-INF/neoforge.mods.toml`, `config.yml`, `sql/migrations/*`, relocated third-party packages,
  and highest class file major version 65 (Java 21).
- A standalone harness run against the test MariaDB (`127.0.0.1:3306/treasury`) using an earlier
  shaded jar applied migrations V1–V24 with the default JDBC URL (no `forceConnectionTimeZoneToSession`);
  the current build compiles and packages the Realty 2.7.0 backend with V25 (live re-test pending),
  then exercised createFreehold/createLeasehold, setPrice, rent/renew/unrent, offers
  (toggle/place/accept/pay/confirm/finalize), payout listing, listing queries and deleteRegion; all
  passed and self-test rows were cleaned up.
- The jar was also tested live on the test server (parent agent): create freehold/leasehold, buy,
  rent, extend, unrent, offer send/accept/pay/reject, history, teleport and delete worked.
