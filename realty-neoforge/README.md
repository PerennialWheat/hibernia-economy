# Realty — NeoForge port

Standalone NeoForge 21.1.268 (Minecraft 1.21.1, Java 21) port of Realty 2.7.x. It wraps WorldGuard
regions with freehold/leasehold contracts, fixed-price sales, rentals, offers, auctions, agents,
plot access, lease modifications, termination, fees/levies, property tax, region profiles/signs,
schematics, subregions and tags, stores everything in MariaDB via the platform-neutral Realty
backend, and moves money through Treasury.

## Build

Requirements: JDK 21 (the build uses a Java 21 toolchain and `--release 21`), network access to
Maven Central, the NeoForged Maven and cursemaven.

```powershell
cd realty-neoforge
.\gradlew.bat build          # compiles + builds the shadow jar
# output: build/libs/realty-1.0.0-neoforge.jar
```

The wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper`) is copied from the monorepo root
(Gradle 9.9.4). The plain unshaded `jar` task is disabled so only the shadow jar is produced.

Bundled and relocated under `io.github.md5sha256.realty.shaded.*` in the shadow jar:
`org.apache.ibatis`, `org.mybatis` (3.6.0, as required by the 2.7.0 backend), `org.mariadb`,
`org.spongepowered`, `org.yaml.snakeyaml`, `io.leangen.geantyref`, `org.jetbrains.annotations`,
`org.intellij.lang`, `com.fasterxml.jackson`, `net.kyori` (Adventure + MiniMessage 4.26.1).
NeoForge/Minecraft platform jars and Google/SLF4J/Log4j/Gson classes are not bundled.
`META-INF/services` entries (including `java.sql.Driver`) are merged and rewritten to the relocated
driver. All class files are Java 21 (major version 65).

`libs/treasury-api-3.0.0-SNAPSHOT.jar` and `libs/business-api-4.0.0-SNAPSHOT.jar` are snapshots of
the monorepo's API modules used as `compileOnly` dependencies; at runtime those classes come from
the installed Treasury and Business mods. The build also compiles against the locally built
`../treasury/build/libs/treasury-1.0.0-neoforge.jar` for `TaxCycleBusEvent` and LuckPerms API 5.4.

## Installation and configuration

Drop `build/libs/realty-1.0.0-neoforge.jar` into the server's `mods/` directory next to Treasury,
WorldGuard, WorldEdit (and optionally Business and LuckPerms). `META-INF/neoforge.mods.toml`
declares `treasury` as required and `business`, `worldguard`, `worldedit`, `luckperms` as optional
soft dependencies.

On first start Realty creates `config/realty/` from the bundled templates:

- `config.yml` — database, legacy create defaults, holding account toggle, auction defaults,
  fallback region box size, settlement sweep interval.
- `query-service.yml` — the private HTTP endpoint used by the standalone `realty-rest` service
  (shared secret, bind host/port, request timeout, resource packs). It is disabled while
  `shared-secret` is empty, exactly like the Paper adapter.
- `settings.yml`, `fees.yml`, `taxes.yml`, `profiles.yml`, `region-tags.yml`, `messages.yml` — the
  upstream Realty operator files, seeded once and merged with new keys on load. Reference copies of
  the shipped defaults are written to `config/realty/defaults/`.
- `migrations/` — the 25 backend SQL migrations copied from the jar (existing files are left alone).

`settings.yml` default parties must resolve (e.g. `default-freehold-authority: { name: DCGovernment,
type: government }`); the legacy `config.yml` `defaults` strings are used as a fallback for optional
create arguments and for party resolution when a settings default is not resolved.

**JDBC URL / time zone:** when `database.url` is empty, `MariaDatabase` builds
`mariadb://<host>:<port>/<database>` and appends `connectionTimeZone=LOCAL` only (not
`forceConnectionTimeZoneToSession=true`, which fails on MariaDB servers without named time zone
tables).

## Layout

- `src/main/java/io/github/md5sha256/realty/{api,database,fees}` — copied from Realty 2.7.0
  `realty-backend-api` and `realty-backend` (Java 21-compatible).
- `src/main/java/io/github/md5sha256/realty/{settings,tax,party,localisation,event,schematic,access,command/util}`
  — ported platform-neutral Realty glue: config records and defaults, tax formula/policy/payers,
  party names/resolution/refusals, `messages.yml` (MiniMessage with `<prefix>`/`<time>` builtins),
  fee/levy catalog compiler, event records, schematic shell-culling/encoding, plot-access name
  parsing, `SetRouting`, `SubregionSelectionValidator`, `LeaseholdChangeSummary`.
- `src/main/java/io/github/md5sha256/realty/economy` — Treasury economy provider, holding account
  and watch, `SaleSettlement` (payout/refund claims and retries), payment results.
- `src/main/java/io/github/md5sha256/realty/neoforge` — NeoForge glue:
  - `Realty` entry point, `RealtyConfig`, `AdventureSupport` (Adventure → vanilla components),
    `MainThreadExecutor`, `Permissions`/`LuckPermsBridge` (command/bypass nodes, group membership,
    extension caps), `PartyNames`, `FirmLookupImpl`/`FirmStaffImpl`, `ActorContexts`,
    `EconomyService`, `NotificationService`, `PlotAccessService`, `FirmClosureService`,
    `PropertyTaxService`, `RegionProfileService`, `ProfileApplicator`, `SignService`,
    `SubregionWandService`, `WorldGuardBridge`, `WorldEditBridge`, `RegionOps`, `Sweeper`,
    `RealtyListeners`, `QueryService` (port of the Paper `query-service` adapter), `FeePreview`.
  - Commands: `RealtyCommands` (core trade/offer/auction/agent/create/delete/transfer/teleport/
    info/list/search/history), `RealtyAdminCommands` (add/remove access, set/unset with routing and
    `--now`, modify, terminate, rentable, rename, redefine, sync, group, fee, levy),
    `RealtyWorldCommands` (tag, cleanup, sign, schematic capture, subregion wand/confirm/delete/
    redefine), `RealtyCommandSupport`.
- `src/main/resources/sql/migrations/` — V1–V25 bundled migrations.
- `src/main/resources/{config.yml,settings.yml,fees.yml,taxes.yml,profiles.yml,region-tags.yml,messages.yml}`
  — bundled templates.

## Implemented

- **Backend**: full copied Realty 2.7.0 backend (`RealtyBackendImpl`, MyBatis 3.6 mappers,
  migrations V1–V25, fees/levies, plot access, succession, schematics).
- **Parties**: `PartyName` grammar and `PartyResolver` (players, government/business/system
  accounts by name or `#id`, mapped groups, archived/authorization/type checks, holding-account
  refusal, ambiguity refusals). `--as <party>` on buy, offer send/pay/withdraw, auction bid/paybid,
  and list; account/group titleholders and landlords; `set titleholder <party>` and transfer.
- **Ownership/leases**: create/register freehold/leasehold (WorldEdit selection or fallback box,
  legacy positional and `--price/--duration/--maxrenewals/--landlord/--authority/--titleholder`
  forms), buy (fee preview and `--confirm <total>`), rent/extend/unrent, delete
  (`--includeworldguard`/`true`), transfer, `set`/`unset` price/rent/duration/maxextensions/
  landlord/titleholder/tenant/authority with `SetRouting` (apply now, schedule, request, refusals,
  `--now`), `modify accept|reject|withdraw|inbox|outbox`, `terminate [--now]` and `terminate cancel`
  (tenant notice-extension charges, refunds on failure), `rentable`.
- **Offers/auctions/agents**: offer send/inbox/outbox/accept/reject/rejectall/pay/withdraw/toggle/
  list; auction create (both upstream `/realty auction <bidDuration> <paymentDuration> <minBid>
  <minStep> [region]` and legacy `auction create <region> ...`)/bid/paybid/cancel/list/info; agent
  invite/accept/reject/withdraw/remove (player-first upstream order and legacy region-first order,
  with invite/accept/reject/withdraw/remove notifications). Offer and bid success messages append
  the fee breakdown (`FeePreview`); partial offer/auction instalments report paid, total, due,
  remaining and the payment deadline.
- **Fees/levies**: `fee set|remove|list|approve|reject`; `levy set|clear|list` (region or
  authority-wide with `--all`); `fees.yml` compiled into the backend levy catalog; sale fee
  previews and confirmations; fee awaiting-approval notifications.
- **Plot access**: `add`/`remove` for players, permission groups (`grp:`/`group:`), account people
  (`gov:`, `bus:`) and firm roles (`bus:Firm/Role`); recorded-member tracking; periodic and
  `/realty sync` WorldGuard reconciliation (`PlotAccessService`); firm-closure succession
  (`FirmClosureService`).
- **Groups**: `group map|unmap|list`.
- **Property tax**: `taxes.yml` rules compiled with `TaxFormula`/`PropertyTaxPolicy`; daily
  collection driven by Treasury's `TaxCycleBusEvent` (dedup keys, exemptions, destination account,
  closed-firm wait).
- **Profiles/signs**: `profiles.yml` flag/priority profiles applied on startup/reload and state
  changes via `WorldGuardBridge.applyFlags`; a full apply clears flags and resets priority to 0
  before applying (so removing profiles clears old flags/priority), while state changes only set
  priority when a profile names one; sign profiles with MiniMessage lines and click commands;
  `/realty sign place|remove|list`; sign interactions (right/left click runs configured
  commands), break cleanup, chunk-load refresh.
- **Tags/cleanup**: `tag add|remove|clear|list` (per-tag permissions/defaults), `cleanup tags`.
- **Schematics**: `/realty schematic capture [region] [--force]` copies the region from the
  player's floor up, encodes with shell culling (`CaptureEncoding`) off-thread and stores it;
  cooldown, volume cap, membership gate.
- **Subregions**: wand (`/realty subregion wand|clear`) with right-click add/left-click undo;
  `/realty subregion confirm <name> [price] [duration] [maxrenewals] [--floor --ceiling] [--tags]`
  (parent auto-detection, freehold/manage checks, blacklist, min volume, sibling overlap, landlord
  selection); `subregion delete [--confirm]` (vacant immediate delete; rented schedules termination
  and marks deletion for the sweep); `subregion delete cancel`; `subregion redefine`.
- **Rename/redefine**: `/realty rename <region> <name>` (DB + WorldGuard rename, sign/profile
  refresh, capture cooldown moved to the new name, grouped-profile warning, tenant notification);
  `/realty redefine <region>` and `/realty subregion redefine <region>` require a WorldEdit
  selection and validate same shape, minimum subregion volume, parent containment, sibling overlap,
  child containment and in-flight captures; capture removal and occupant notification.
- **Notifications**: `NotificationService` delivers counterparty notices to online players from
  lifecycle events (buy, offer/auction won, outbid, cancellations, payment expiries/refunds, sale
  proceeds/fees, rent/unrent, lease expiry/modification/termination, firm closure, agent
  invite/accept/reject/withdraw/remove, region redefined, etc.), with party expansion through
  Treasury account managers and LuckPerms group members.
- **Permissions**: every command node (`realty.command.*`, including basic player commands
  info/list/search/history/buy/rent/unrent/extend/teleport/transfer/offer/auction/agent, admin
  set/unset/modify/terminate/rentable/fee/levy/rename/redefine/sync/group, world
  tag/cleanup/sign/schematic/subregion, and module list/reload) is gated; operators/console pass
  all checks; bypass/tag nodes and extension-cap nodes (including inherited LuckPerms nodes) are
  evaluated through LuckPerms when present.
- **Modules**: `/realty module list` and `/realty module reload <chat-adapter|query-service>`
  expose the built-in NeoForge adapters.
- **Query service**: `QueryService` serves the secret-authenticated HTTP endpoints expected by
  `realty-rest` (health, resource-pack, region dimensions/members/regions-at, player and account
  names), reading WorldGuard on the main thread and names from the server/Treasury/Business.
- **Firm closure**: `/realty sync` runs closed-firm plot succession before reconciling plot access.
- **World projection**: loaded levels are projected into `realtyworld` on level load and startup.
- **Sweeper**: holding-account watch/pause, expired auction bidding/payments, pending sale
  finalization, payouts/refunds with retries and stuck-instalment reporting, expired/terminated
  leaseholds, marked subregion deletion, periodic firm-closure + plot-access sync.
- **Command aliases**: `/realty` and `/rl`.

## Known gaps / limitations

- **Message/command parity**: feature and core commands render through `messages.yml` (info, list,
  search results, history, buy/rent/unrent/extend, offers, auctions, agents, fees, levies,
  rename/redefine, modules, reload). Remaining literal text is limited to usage hints for missing
  greedy arguments, infrastructure failures (Treasury/WorldGuard unavailable), and the NeoForge
  extensions `/realty search <query>` and `/realty auction list`.
- **No Paper-only adapters**: PlaceholderAPI expansion, CarbonChat channel, Essentials adapter,
  player-notifications plugin module, Plan analytics extension, Vault fallback economy, Paper
  native dialogs/GUIs (replaced by chat results and wand/command flows). The standalone
  `realty-rest`/`realty-explorer` processes are not bundled, but `QueryService` implements the
  HTTP seam they expect. Notifications are delivered to online players only (offline
  mail/notification plugins are absent).
- **Subregion UI**: creation/redefinition uses command arguments (`--floor`, `--ceiling`,
  `--tags`) rather than the multi-step Paper dialog; geometry validation covers parent
  containment, blacklist, min volume, sibling overlap and basic name checks.
- **Schematics**: capture copies blocks with WorldEdit on the server thread (encoding and shell
  culling run off-thread) and does not strip block-entity payloads; there is no paste/download
  command (matching upstream, which serves captures to the web explorer).
- **`delete`** is a raw admin delete; it does not refuse occupied leaseholds (upstream `delete` is
  also raw; `subregion delete` handles occupied leaseholds).
- **`search`** supports query matching and `search results` filters through `SearchMapper`
  (contract type, tags, price range, occupancy, page); the Paper search dialog is not ported.
- **Group membership** is read through LuckPerms (`group.<name>` permission / nodes); Vault
  permission service is not present on NeoForge (LuckPerms is the permission source).
- **Holding account**: if Treasury's SYSTEM holding account cannot be created/checked, offer
  acceptance/instalments report an honest "holding account unavailable" error.
- **Config reload**: `/realty reload` reloads all YAML files, recompiles levies, re-resolves
  default parties, re-applies profiles/signs; database connection changes and sweep interval need
  a restart. Auction defaults and legacy create defaults are read from `config.yml`.

## Verification done

- `.\gradlew.bat build` succeeds with JDK 21; shadow jar (~5.9 MB) contains relocated libraries
  (including Adventure/MiniMessage) and no platform-split `com.google.gson` classes.
- Live-tested on the NeoForge 21.1.268 test server with two Fabric 1.21.1 clients (op `client1`,
  normal `client2` with a temporary `realty.command.*` grant):
  - Startup/reload: backend ready, Treasury economy connected, config seeding/merge, `/realty
    version|help|help <category>|reload|levy list|sync`.
  - Freehold create/info/list/buy/offer toggle/send/accept/pay (with fee breakdown, holding account,
    payout and notifications)/set price/unset price/rename/sign place/list/click.
  - Leasehold create/rent/extend/unrent, tenant proposal + landlord inbox/accept, landlord
    scheduled duration change applied on renewal, `--now`, termination with notice charge, cancel.
  - Fees/levies (`fee set/list/remove`, `levy set/clear/list`, authority-wide levy), plot access
    (player, permission group `grp:`/`group:`, government account, business firm, remove),
    group map/list/unmap, rentable, tags, cleanup, schematic capture + cooldown, subregion
    wand/confirm/delete/scheduled delete/cancel/redefine, agent invite/accept/remove, teleport.
  - Auction create/bid/info/list, sweeper moving bidding to payment, win notification, paybid
    finalize; daily property tax trigger via `/tax trigger daily` (4 plots owned -> $17.24 charged).
  - `--as bus:TestCo` firm purchase with account titleholder, later sale by authorizer, sign text
    refresh on state changes; profile priority applied on reload and sign text/click command run.
  - Final parity pass: non-op denial for basic commands (list/info/module) and restored access;
    messages.yml formatting for info/list/search results/history; offer fee breakdown and partial
    payment (`Paid 20.00 of 52.50`, deadline), full payment and title transfer; upstream
    `/realty auction <bidDuration> <paymentDuration> <minBid> <minStep> <region>` with fee
    breakdown on bid and formatted `auction info`; agent invite/accept/remove/withdraw in both
    argument orders with notifications; fee set -> awaiting approval -> approve and reject; firm
    creation, `--as bus:` purchase, disband and `/realty sync` passing the plot to the proprietor;
    profile removal clearing flags/priority and restore re-applying them; capture cooldown moving
    across rename; redefine refusing missing selection/same shape/child outside, removing capture
    and notifying the occupant; `module list|reload`; query-service enabled via reload, endpoint
    checks (health, auth 401, dimensions, regions-at, player name, members) and disabled again;
    reload message key.
- Test data (regions `rtest1`-`rtest3`, `rchild`, temporary client2 operator status) was cleaned
  up after the run.
