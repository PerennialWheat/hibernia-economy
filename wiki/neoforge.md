# Working on the NeoForge port

Use this page for the 1.21.1 server. The wiki also tracks upstream design history.
Check the [pinned dependencies](../.github/workflows/neoforge.yml) and the
[server installation guide](../NEOFORGE-DEPLOY.md) before a deployment.

## Choose the right checkout

| Work | Location | Branch | Result |
|---|---|---|---|
| Treasury, Business, TreasuryAPI, Flyway, economy REST and Explorer | This repository | `neoforge` | Three server mods, separate services |
| Shared command, configuration, message and menu code | [hibernia-framework](https://github.com/PerennialWheat/hibernia-framework/blob/neoforge/docs/neoforge.md) | `neoforge` | Composite library bundled by Treasury |
| Land, region integration and property web app | [realty](https://github.com/PerennialWheat/realty/blob/neoforge/realty-neoforge/README.md) | `neoforge` | Realty mod and optional companion |
| Shops, listings, stock, auctions and storage | [Elements Economy](https://github.com/PerennialWheat/Elements-Economy/blob/hibernia/docs/HIBERNIA.md) | `hibernia` | Server mod |
| Currency and shop contracts | [Elements Vault](https://github.com/PerennialWheat/Elements-Vault/tree/hibernia) | `hibernia` | Server API mod |

Use Java 21, Python 3, Git and the wrappers in the respective repositories.
Use Docker for Realty database tests. Follow the [checkout and build sequence](../NEOFORGE.md#checkouts).
A version label on its own does not identify all six jars. Record the full
revisions and hashes together. Do not publish dependencies to the upstream
maintainer's registry. Build from source and run the production wrappers
sequentially because they share outputs.

## Follow a command

| In game | Implementation and checks |
|---|---|
| `/bal`, `/pay`, `/eco`, `/transactions` | [Treasury routes](../treasury/src/main/java/io/paradaux/treasury/commands). Compare player and operator access. Treasury owns overlapping wallet commands regardless of Elements guard settings. |
| `/firm menu`, `/business chat` | [Business routes](../business/src/main/java/io/paradaux/business/commands). Check the current firm, employee role and server permissions. Chat uses NeoForge's game event. |
| `/treasuryapi help` | [Key and account routes](../treasury-api-plugin/src/main/java/io/paradaux/treasuryapi/commands). Keep credentials out of screenshots, logs and commits. |
| `/shop manage`, `/ah` | Elements owns gameplay. [Treasury integration](../treasury/src/main/java/io/paradaux/treasury/elements) supplies credits, settlement, account checks and registry updates. |
| `/find`, `/shop deliveries` | Treasury reads registered offers and records interrupted shop delivery decisions. The `chestshop_*` schema names and REST paths are retained. |
| `/realty search`, `/realty subregion wand` | [NeoForge Realty adapter](https://github.com/PerennialWheat/realty/blob/neoforge/realty-neoforge/README.md#player-screens). Check WorldGuard rights and Treasury party resolution separately. |

Paid sales, tax, free trades, auction holds and collection are distinct records.
Use [financial recovery](../economy-explorer/docs/admin/financial-recovery.md)
to check them. Never run a Paper sign scanner or backfill against Elements data.

## Verify changes

1. Run the [source builds](../NEOFORGE.md#build-and-verify). Keep the Paper
   fixtures for future merges. Consult the [test inventory](../NEOFORGE-PAPER-TESTS.md)
   when porting a changed contract.
2. In `economy-explorer`, use `npm ci` on a fresh checkout, configure the local
   environment from `.env.example` and run `npm run dev`. Open `/docs`.
   Run `npm test -- test/unit/docs test/components/DocsSidebar test/components/DocTopNote`.
   Public pages use Markdown front matter. Keep staff pages under `docs/admin/`
   and add their links to `components/docs/DocsSidebar.tsx`. Check anonymous
   and authorized navigation separately.
3. For the property site use the [Realty web build](../realty/realty-web/README.md).
   Its API reads the Realty schema and optionally calls the private query service.
   An economy REST token cannot replace that shared secret.
4. Exercise changes on an isolated server with two accounts. Check console
   errors, actual inventory, ledger postings and permissions. For payments,
   follow the [SQL tracing procedure](../NEOFORGE.md#queue-limits-and-sql-regression-testing).
   Restore the fixture and stop the server after testing.

## Review upstream changes

Read the [merge procedure](../NEOFORGE.md#reviewing-an-upstream-merge).
Keep the shared implementation and documentation when behavior matches.
Check new command registrations against help, server permissions, examples and
the [Explorer reference](../economy-explorer/docs/reference/index.md).
Review [migration numbering](../NEOFORGE.md#flyway-migration-numbering) before
adding SQL. Preserve previously applied migrations. Update the submodule
pointers and pinned Elements revisions after the corresponding builds pass.

## Short handoff for a focused review

> Run `python -B ops/port-check.py` from the economy root. Read the relevant
> [checklist](../NEOFORGE-CHECKLIST.md) entry and inspect only the changed paths and
> their callers first. For a merge, use the [merge report](../NEOFORGE.md#reviewing-an-upstream-merge)
> with `--summary` and expand the affected categories. Reuse earlier evidence only if the
> revisions and conditions still match. Report the changed behavior, smallest reproducer,
> tests run and remaining uncertainty. Keep raw logs local.

Ask the questions that fit the change.

- Can a menu opened before expiry, reload or permission revocation still submit an action?
- Can a hopper, unloaded chunk or failed registry read turn unknown stock into zero stock?
- If money committed but delivery did not, which durable record distinguishes a retry from a duplicate?
- Do two different account names resolve to the same account before work is scheduled?
- Does a removed upstream file have a replacement under a new path or migration number?
- Did a new command reach the dispatcher, non-operator permissions, both Elements trees
  where applicable and the guide visible to that player?
