# NeoForge 1.21.1 release readiness

**Recommendation after 11O and 11P** — proceed to staging with a matched candidate
after its [full workflow](https://github.com/PerennialWheat/hibernia-economy/actions/workflows/neoforge.yml)
passes. Production sign-off remains open. Match the run's head SHA to the candidate
and verify the checksums before testing. No deployment or public release is part of this review.

The measurements used economy base `6f5d1ad4` with the 11O changes, Realty `73bf1278`,
framework `feb469b5`, Elements Economy `70c7d116` and Vault `850a7c91`.
Use the checked-in gitlinks and workflow pins when rebuilding. Elements replaces ChestShop.
Keep the deferred Vault 1.1 merge separate. Use the [merge guide](NEOFORGE-DIVERGENCES.md)
for upstream changes and [installation guide](NEOFORGE-DEPLOY.md) for deployment.

## Decisions before deployment

1. Check an isolated copy of the actual target backup for ledger discrepancies, missing sale
   rows, orphan previews and unresolved deliveries. Local historical fixtures are not evidence
   about the target data. Preserve manual review whenever an automatic replay could duplicate
   items or funds. Keep a restorable database and world backup from the same point.
2. Verify the exact modpack and client versions separately. Exercise inventory automation,
   permissions, menu rendering, forced chunk restoration and restart recovery. The current
   results cover a disposable server and selected integrations. Physical power loss and
   storage failure remain outside the JVM restart tests.
3. If government API keys are enabled, explicitly revoke credentials when removing access.
   An empty synchronized membership snapshot can leave a key usable under the upstream
   stale-sync rule. Verify the [key procedure](wiki/government-api-keys.md). Confirm a real
   AFK context provider if using salary exclusions. Check reverse proxy limits with real traffic.
4. Require the hosted MariaDB suites, headless multiplayer and restart checks on the
   candidate. Docker was unavailable on the local machine during this batch. Local evidence
   includes a separate MariaDB 11.4.5 instance, native server and Java tests. Monitor reset
   lock timeouts in Windows test runs. Review the [20 retained Paper fixtures](NEOFORGE.md#remaining-paper-fixtures-after-11l)
   if platform dependencies change.

## 11O measurements

Times are milliseconds from one Windows host with Java 21. Use these to reproduce and
compare changes on the same hardware. They are not capacity guarantees.

### Realty recorded access

A sample adds N player IDs and forgets the same N in two committed calls to
`recordAccessMembers`. Five warmups preceded 20 samples per size. The synthetic database
contained 10,002 regions with one contract each. This isolates synchronous SQL cost and
excludes WorldGuard edits, role resolution and network latency to a remote database.

| Members | Before median / p95 | After median / p95 |
| ---: | ---: | ---: |
| 1 | 5.47 / 6.02 | 5.44 / 5.93 |
| 25 | 9.98 / 11.13 | 6.11 / 6.81 |
| 250 | 41.19 / 49.33 | 9.28 / 11.81 |
| 1,000 | 146.25 / 155.70 | 17.09 / 18.58 |

A second run at 1,000 members measured 20.44 / 23.49. A MyBatis executor-only batch
measured 111.51 / 116.62. The selected implementation sends at most 250 UUIDs per SQL
statement, retains the single-member path and commits once per caller transaction.
It records additions before granting access and forgets removals after WorldGuard removal.
Overlap, duplicate insertion and a second region were checked against MariaDB. The
`PlotAccessTest` regression exercises the same cases. Mass changes across many regions
can still block ticks. Profile the real group distribution before introducing asynchronous
writes or changing the order of operations.

### Search, expiry and shop sorting

Each row uses five warmups and 50 measured calls. Realty used the MariaDB mapper with
5,001 priced freeholds and 5,001 vacant leaseholds, no tags or world filter, either
occupancy, and the first ten highest-priced results. The expiry scan had no due tenants.

| Operation | Median | p95 |
| --- | ---: | ---: |
| Search count | 19.26 | 20.46 |
| Search page | 31.03 | 33.82 |
| Expiry scan | 0.37 | 0.46 |
| Default shop order, 1,000 matches | 0.46 | 1.06 |
| Default shop order, 10,000 matches | 4.71 | 5.80 |
| Default shop order, 50,000 matches | 36.48 | 39.84 |
| Cheapest first, 50,000 matches | 36.08 | 41.95 |

Shop runs created fresh FindState instances over in-memory FoundShop lists with randomized
prices and distances. They exclude SQL, item rendering and cold JVM startup. Both search
and sorting already run off the game thread. Retain fresh results and current indexes.
Recheck repeated count queries under concurrent use and with realistic tag and occupied
lease distributions before adding caches or indexes.

### Chunk loading

With seed 1102, normal terrain, view and simulation distance 4, no players or shops, force
load a remote 8 by 8 chunk square from 8192,8192 to 8319,8319. Sample `tick query`
after 5.2 seconds, remove the ticket, verify the central position unloads and repeat.
Each sample covers 100 ticks. Idle p99 was 2.5 ms. First generation averaged 6.6 ms with
p95 34.0 and p99 80.0. Four reloads had p99 15.9, 11.8, 11.4 and 12.5 ms.

Java Flight Recorder sampled chunk management and serialization on the server thread and
terrain generation on workers. Two of 133 server-thread execution samples included
Hibernia, Elements or Realty frames. Sampling cannot assign the longest tick to one
method. The empty-world control can itself exceed 50 ms. Keep the registry recovery sweep
and compare against populated chunks on the deployment modpack before tuning it.

## 11P verification

The [mutation checks](NEOFORGE.md#mutation-checks-and-upstream-overrides) detected 271/283
common mutants, 51/51 in the selected Treasury rules and 37/37 in the selected Business
rules. Business initially detected 31/37. Discord invite boundaries and absent debit
periods account for the new coverage. Review changed and retained overrides in the
CI divergence report on every merge. See the [checklist](NEOFORGE-CHECKLIST.md)
for remaining deployment and monitoring work.
