---
title: Plugin configuration
order: 10
description: Where each economy plugin's config lives, how reloads work, and how to apply changes.
---

# Plugin configuration

A reference to the configuration files behind the economy plugins — **Treasury**,
**Elements: Economy**, **Business**, and **Realty** — and what each setting does. These are
server-side files (`config/<component>/…` on NeoForge), edited on the host, not from the website.

> [!CAUTION]
> Treasury is the economy **system of record**. A bad value in `database.*` or a malformed
> currency/format pattern can stop a plugin from enabling. Change one thing at a time and
> keep a backup of each file.

## Per-plugin guides

- **[TreasuryAPI and services](/docs/admin/config-services)** — use `config/treasuryapi/config.yml` and restart after changes.

- **[Treasury configuration](/docs/admin/config-treasury)** — accounts, currency, tax
  cycles, balance/income tax, salaries, database.
- **[Business configuration](/docs/admin/config-business)** — firm ownership limit and the
  weekly firm balance tax.
- **[Shop configuration](/docs/admin/config-chestshop)** — Elements trade limits, `/find`, WorldGuard and rules
  and sales-tax percentages (Treasury collects the resulting tax).
- **[Realty configuration](/docs/admin/config-realty)** — property **tax** (the formula,
  ordered rules and exemptions), sale levies and default parties, plus leases, signs, and tags.

## When changes take effect

Reload behaviour differs by plugin — this trips people up, so check before you assume an
edit is live:

| Plugin | How to apply a change |
|---|---|
| **Treasury** | **`/treasury reload` applies most changes live** — it re-reads `config.yml` + `messages.properties`, refreshing salaries, tax brackets/rates, government account names, and log level. Only `database.*`, the tax/salary schedule intervals, and the `economy.format` currency pattern need a restart. |
| **Business** | **`/business reload` applies most changes live** — it re-reads `config.yml`, refreshing the firm ownership limit, the creation cooldown, and the balance-tax brackets (plus message strings). Only the database connection needs a restart. |
| **Elements: Economy** | **`/economy reload`** re-reads the Elements config files live (switches marked `(restart)` need a restart). Treasury-side shop settings live in `config/treasury/config.yml` and reload with `/treasury reload`. |
| **Realty** | **`/realty reload` applies most changes live**, including `taxes.yml` (it takes effect on the next tax cycle). A changed database is migrated before switching. Check the log to confirm which backend is active. |

## How the pieces fit together

- **Treasury** owns all money and runs the **tax cycles** (daily/weekly/monthly). It only
  *fires* a cycle event on schedule; the other plugins **listen** and collect their own
  tax during it. So a cycle does nothing unless something is registered for it.
- **Realty** property tax runs on Treasury's **daily** cycle. **Business** balance tax runs
  on the **weekly** cycle. Both pay into a Treasury government account (default
  `DCGovernment`).
- **Elements shops** store no money — every trade moves funds through Treasury, and shop
  sales tax is collected by Treasury's tax API into Treasury's default tax account.

## Website and API services

[TreasuryAPI and service configuration](/docs/admin/config-services) covers the
key issuer, Keycloak, REST API, Explorer, Redis and monitoring.
