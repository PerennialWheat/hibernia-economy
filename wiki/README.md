# Hibernia Economy — Developer Wiki

Technical documentation for people building **on** or **inside** Hibernia Economy.
This is a plain folder in the repo (not a GitHub wiki) so it versions alongside
the code.

> Looking for the **player / server-admin** guide instead? That's the user-facing
> docs in [`economy-explorer/docs/`](../economy-explorer/docs/index.md), served
> live at `/docs` on any Economy Explorer deployment.

## Contents

- **[NeoForge project map](neoforge.md)** and [installation guide](../NEOFORGE-DEPLOY.md)

- **[NeoForge build and migration guide](../NEOFORGE.md)**
- **[Paper self-hosting](self-hosting.md)** — stand up your own economy: database, plugins, first start, how money enters the ledger, REST API and Explorer.

- **[Release feature flags](feature-flags.md)** — guard incomplete mechanics and Explorer features, manage rollout and disable safely.

- **[Firm access rollout](firm-access-rollout.md)** — the staged rollout of granular firm permissions and the three flags that control it.
- **[Browser password recovery](password-recovery.md)** — Java and Bedrock recovery through the Explorer.
- **[Government API keys](government-api-keys.md)** — issue scoped tokens, verify access and check paused webhook deliveries.
- **[Business direct debits](direct-debits.md)** — verify collection rules, trace payments and handle pauses.

- **[Architecture](architecture.md)** — the big picture: the ledger as source of
  truth, how components talk, and how money flows.
- **[Components](components.md)** — what each project is, its stack, and where
  things live inside it.
- **[Build & test](build-and-test.md)** — the single root Gradle build, every
  build task, Treasury's shadow jar, and how to run the tests.
- **[Database](database.md)** — the shared schema, Flyway migrations, and how
  deploys are gated.
- **[CI/CD](ci-cd.md)** — the GitHub Actions workflows, container builds, and the
  release flow.
- **[Tenant documentation notes](explorer-doc-notes.md)** — configure public page-top notes per deployment.
- **[Explorer verification](explorer-verification.md)** — redesign budgets, browser checks, analytics and deployment evidence.
- **[Explorer coverage](explorer-coverage.md)** — Vitest 5 migration evidence, coverage baselines and regression gates.
- **[Release runbook](release-runbook.md)** (historic, V42 cutover) — the order of operations for a
  release that changes the schema: backup, stop, migrate, deploy, verify, rollback.
- **Elements shops (NeoForge):** `treasury` mirrors Elements: Economy shops into `chestshop_shop` / `chestshop_sale`; `/find`, toggles, WorldGuard and server-shop account routing live in Treasury's `elements` and `find` packages. See [architecture](architecture.md) and [database](database.md).
- **Historical Paper ChestShop notes (not built in the NeoForge port):** [shop registry backfill](shop-registry-backfill.md), [sale links](chestshop-sale-backfill.md), [staging parity](chestshop-staging-parity.md), [add-on compatibility](chestshop-add-on-compatibility.md), [hopper updates](chestshop-hopper-updates.md).
- **[Conventions](conventions.md)** — the rules that keep the monorepo coherent.

- **[Documentation coverage](documentation-coverage.md)** — PAR-498 audit baseline, feature map and maintenance checks.

- **[Account resolution audit](account-resolution-audit.md)** — collision policy, recurring checks and historical remediation (PAR-144).

## Quick links

- [Business async Bukkit audit (ADT-70)](business-async-bukkit-audit.md) — call sites and thread-boundary verification.
- [Repository README](../README.md)
- [Contributing](../CONTRIBUTING.md) · [Security](../SECURITY.md)
- [Discord (Hibernia Economy)](https://discord.gg/b88K3ETeHS) — support, ideas, and
  issue tracking
- [Issue tracker (taskl.ie)](https://app.taskl.ie/w/paradaux) — we use taskl.ie, not GitHub Issues

## Orientation in 60 seconds

- Treasury owns the ledger. Elements holds shop and auction state. Realty
  manages property contracts. Back them up together.
- Use [the port map](neoforge.md) for builds, command owners and checks.
  Economy Flyway and Realty have separate migration histories.
- Work on `neoforge` for the parent and submodules and `hibernia` for
  Elements. Retain upstream `main` as the comparison source.
- This wiki is for developers. Player and operator pages live in
  [Economy Explorer](../economy-explorer/docs/index.md).
