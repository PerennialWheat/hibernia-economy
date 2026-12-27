# NeoForge installation and recovery

Use a private staging server for the first run. The release candidate targets
Minecraft 1.21.1, NeoForge 21.1.268 and Java 21. Keep the Git revisions and
checksums of the release alongside the backup. The local candidate includes
`revisions.json`, `SHA256SUMS`, six server mods and four config templates.
The optional web applications and third-party dependencies are separate.
See the [build guide](NEOFORGE.md)
for source checkouts and the rolling version format.

## Auction deployment decision

Elements enables auctions by default. The 9A preview improvements cover menu reads.
A confirmed auction bid still performed synchronous database work. For a new server
that requires zero server-thread financial SQL, set `enabled = false` under
`[auction_house]` in `config/elements_economy/features.toml` and restart before
players join. On an existing server, reconcile active auctions, held bids and
collection boxes before disabling access.

## Install

1. Start with a stopped NeoForge installation. Verify the candidate's checksums
   before copying the six jars in `mods/`. Use one matching set of Treasury,
   Business and TreasuryAPI, plus the pinned Elements Vault, Elements Economy
   and Realty jars. Remove superseded copies. Keep web applications, plain
   library jars, the Paper plugins and legacy ChestShop out of `mods/`.
2. For the tested integration, install WorldEdit 7.3.8, the NeoForge WorldGuard
   7.0.12 port and LuckPerms NeoForge 5.4.150. Preserve permissions and region
   data on upgrades. Use normal authenticated logins on a public server.
3. Create an empty MariaDB database for a new installation. Follow the
   [database setup](wiki/self-hosting.md#1-prepare-the-database) for grants.
   Treasury runs the fork's Flyway migrations on startup. If using a separate
   migration login, configure both values in `database.migrations`. Allow
   Realty to manage its own schema. Never target these databases with test jobs.
4. Before first boot, copy the following templates from the release revision
   (or use the corresponding files under `templates/` in the archive)
   and fill in `host`, `port`, `database`, `username` and `password` under `database`
   in each. Replace every placeholder. Keep secrets outside version control.

   | Source template | Server file |
   | --- | --- |
   | [Treasury](treasury/src/main/resources/config.yml) | `config/treasury/config.yml` |
   | [Business](business/src/main/resources/config.yml) | `config/business/config.yml` |
   | [TreasuryAPI](treasury-api-plugin/src/main/resources/config.yml) | `config/treasuryapi/config.yml` |
   | [Realty](realty/realty-neoforge/src/main/resources/config.yml) | `config/realty/config.yml` |

5. Give TreasuryAPI a private random `api.jwt-secret` and use identical key
   material in the REST service when enabled. Keep the Elements overlap guard
   enabled. The default store is under `elements_economy/store/`. If moving
   an existing server, retain the configured storage backend and its data.
   Do not import old ChestShop records.
6. Boot with player access restricted. Check that the three economy versions
   agree and that Flyway and all mods start. A new database has no
   `GovSecurity` account. With the stock Realty settings, run
   `gov account create GovSecurity` once from the console, then `realty reload`.
   Alternatively set both authority and landlord in `config/realty/settings.yml`
   to an existing government account and reload. Confirm the two unresolved
   default-party errors are gone before selling land.
7. Run optional REST and web applications separately. Match Explorer to the
   [fork migration numbers](NEOFORGE.md#flyway-migration-numbering). Configure
   [Realty Web](realty/realty-neoforge/README.md) with a private query endpoint
   and matching shared secret if live geometry and player names are required.
   External announcements and the two new key checks start disabled. Review
   the [flag rollout instructions](wiki/feature-flags.md) before enabling them.

## Acceptance checks

Use disposable accounts and a private region on staging. Check `/treasuryapi`,
`/bal`, a two-way payment and an insufficient-funds refusal. Buy one item
while a payment is in progress, sell it back and retry with a full inventory.
Check ownership after a Realty purchase and verify ordinary players cannot
delete the region. Stop cleanly, restart and compare balances, inventory,
shop prices, land ownership and `/shop deliveries`. Investigate unexpected
holds before admitting players.

The first query should return no rows. The second shows the latest applied
version and any recorded migration failures.

```sql
SELECT t.txn_id, COUNT(p.posting_id), SUM(p.amount)
FROM ledger_txns t LEFT JOIN ledger_postings p ON p.txn_id = t.txn_id
GROUP BY t.txn_id HAVING COUNT(p.posting_id) < 2 OR SUM(p.amount) <> 0;

SELECT MAX(CAST(version AS UNSIGNED)), SUM(success = 0)
FROM flyway_schema_history;
```

## Upgrade and recovery

1. Restrict joins and stop all writers, including REST, workers and any other
   servers sharing the database. Drain payments, run `save-all flush`, then
   `stop`. Wait for the process to exit and check that Elements saved storage.
2. Preserve the exact previous mod set, configs, all world directories with
   player and WorldGuard data, LuckPerms, Elements storage and all Treasury
   journals together. Include external storage and Realty schematic data if
   configured separately. With writers still stopped, back up MariaDB using
   a credential file with restricted access. For example, for database `treasury`
   use the following command and keep the dump private.

   ```sh
   mariadb-dump --defaults-extra-file=/secure/backup.cnf --single-transaction --routines --events --triggers --hex-blob --result-file=treasury.sql treasury
   ```

3. Rehearse recovery into a separate empty database. Use the MariaDB client's
   `source /path/to/treasury.sql` with that database selected. Confirm that
   trigger and routine definers exist. Restore the matching file snapshot in
   a separate directory. Point every component at the restored database,
   including any URL overrides. Check the acceptance criteria before cutover.
4. If startup or validation fails, keep access closed. Preserve logs and failed
   state for review. Restore the complete matched backup and previous binaries.
   Never renumber applied migrations, delete journal entries or assume an older
   jar can read a newer schema. If writes already resumed, reconcile intervening
   trades before restoring anything. Follow the [delivery review procedure](NEOFORGE.md#operator-review)
   for ambiguous item or money movement.
